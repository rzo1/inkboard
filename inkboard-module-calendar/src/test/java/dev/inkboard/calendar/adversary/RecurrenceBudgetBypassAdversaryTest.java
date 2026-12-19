package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Round 3: bypasses of {@code RecurrenceBudget}. Each rule passes the per-period estimate (it is
 * accepted as a small set), yet makes ical4j allocate without bound or run for minutes.
 *
 * <ol>
 *   <li><b>BYWEEKNO outside YEARLY.</b> {@code RecurrenceBudget} counts BYWEEKNO only for
 *       {@code FREQ=YEARLY}, but ical4j's {@code ByWeekNoRule} <em>expands</em> for every frequency
 *       (it has no limit branch). {@code FREQ=SECONDLY;BYWEEKNO=1} is estimated at 1 date per period;
 *       ical4j moves every second into ISO week 1, i.e. before the window, so no candidate reaches
 *       the window end and generation walks second by second until week 1 of the next year
 *       (4 s CPU for 24 bytes of RRULE). A repeated list ({@code BYWEEKNO=1,1,1,...}) multiplies
 *       every period unnoticed: 50 copies 104 s, linear.</li>
 *   <li><b>COUNT plus any BY part disables every skip-ahead.</b> ical4j skips ahead only without
 *       COUNT; {@code CalendarExpander.ruleDates} skips with COUNT only if the rule contains no "BY".
 *       {@code FREQ=SECONDLY;COUNT=2000000000;BYMONTH=1,...,12} (estimate: 1 per period; BYMONTH only
 *       limits) with DTSTART 2023 walks every second from DTSTART and keeps each one before the
 *       window in the spliterator's {@code invalidCandidates} HashSet: OutOfMemoryError at -Xmx256m
 *       after 19 s. The design claims "the 20,000-candidate limit applies" here; it does not, ical4j
 *       4.5.0 counts {@code maxCount} only for dates inside the range.</li>
 *   <li><b>No bound per feed</b>, see the test below.</li>
 * </ol>
 *
 * <p>Expected: the feed is expanded within a few seconds and a small heap, the bad series becomes
 * a {@code FeedProblem}, and the good event of the same feed is kept. A fix could use ical4j's own
 * {@code Recur#getMaxCandidatesPerPeriod()} (counts BYWEEKNO for every FREQ), reject BYWEEKNO
 * outside YEARLY (RFC 5545 forbids it), and bound the number of periods walked before the window
 * for COUNT rules (or reject COUNT rules whose skipped prefix would be too long).
 */
class RecurrenceBudgetBypassAdversaryTest {

    static String feed(String rule, String dtstart, LocalDate firstDay) {
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Adversary//EN\r\n"
                + "BEGIN:VEVENT\r\nUID:bomb\r\nSUMMARY:Bomb\r\nDTSTART:" + dtstart + "\r\nRRULE:" + rule + "\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:" + firstDay.toString().replace("-", "") + "T100000Z\r\nEND:VEVENT\r\n"
                + "END:VCALENDAR\r\n";
    }

    /** Child JVM: args = rule, dtstart, window first day, days. Prints one RESULT line. */
    public static void main(String[] args) {
        ExpansionWindow window = ExpansionWindow.days(LocalDate.parse(args[2]), Integer.parseInt(args[3]),
                ZoneId.of("Europe/Berlin"));
        long t0 = System.nanoTime();
        try {
            String ics = args[0].equals("--file")
                    ? java.nio.file.Files.readString(Path.of(args[1]))
                    : feed(args[0], args[1], window.firstDay());
            CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics, window,
                    Instant.parse("2026-01-12T00:00:00Z"));
            boolean good = snapshot.events().stream().anyMatch(e -> e.uid().equals("good"));
            System.out.println("RESULT ok good=" + good + " events=" + snapshot.events().size()
                    + " problems=" + snapshot.problems() .size() + " ms=" + (System.nanoTime() - t0) / 1_000_000);
        } catch (Throwable t) {
            System.out.println("RESULT thrown " + t + " ms=" + (System.nanoTime() - t0) / 1_000_000);
        }
    }

    static String runChild(String rule, String dtstart, String firstDay, int days, int timeoutSeconds)
            throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process process = new ProcessBuilder(List.of(java.toString(), "-Xmx256m", "-XX:+UseSerialGC",
                "-cp", System.getProperty("java.class.path"),
                RecurrenceBudgetBypassAdversaryTest.class.getName(), rule, dtstart, firstDay, Integer.toString(days)))
                .redirectErrorStream(true)
                .start();
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return "RESULT timeout after " + timeoutSeconds + " s";
        }
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return out.lines().filter(l -> l.startsWith("RESULT")).findFirst().orElse("RESULT none: " + out);
    }

    /**
     * 1. Measured with this harness: {@code FREQ=SECONDLY;BYWEEKNO=1} 4 s; with the value repeated
     * 10 times 23 s, 50 times 104 s (linear, 2,000 repetitions would be over an hour). Estimate: 1.
     */
    @org.junit.jupiter.api.Test
    void byWeekNoUnderSecondlyIsNotCountedAndRunsForMinutes() throws Exception {
        String weeks = String.join(",", java.util.Collections.nCopies(50, "1"));
        assertThat(runChild("FREQ=SECONDLY;BYWEEKNO=" + weeks, "20260101T000000Z", "2026-01-12", 7, 30))
                .as("BYWEEKNO expands for every FREQ in ical4j; the budget must count it or reject it")
                .startsWith("RESULT ok good=true");
    }

    /**
     * 3. <b>No bound per feed.</b> Every series is capped at 1,000 occurrences, but the number of
     * series is not: a 419 KB feed of 5,000 VEVENTs with {@code RRULE:FREQ=MINUTELY} (estimate 1 per
     * period, far below every limit) expands to 5 million {@code CalendarEvent}s:
     * OutOfMemoryError at -Xmx256m after 18 s. The 10 MiB body limit allows ~25x that. (500 events
     * at the 10,000 bound took 4 s and returned 500,001 events; 2,000 of them did not finish in 200 s.)
     * Expected: a total budget per payload (events and ical4j candidates), reported as a FeedProblem.
     */
    @org.junit.jupiter.api.Test
    void manySmallSeriesInOneFeedExhaustTheHeap(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n");
        for (int i = 0; i < 5_000; i++) {
            ics.append("BEGIN:VEVENT\r\nUID:m").append(i)
                    .append("\r\nDTSTART:20261201T000000Z\r\nRRULE:FREQ=MINUTELY\r\nEND:VEVENT\r\n");
        }
        ics.append("BEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:20261201T100000Z\r\nEND:VEVENT\r\n")
                .append("END:VCALENDAR\r\n");
        Path file = java.nio.file.Files.writeString(dir.resolve("many.ics"), ics);
        assertThat(runChild("--file", file.toString(), "2026-12-01", 7, 60))
                .as("the per-series cap does not bound a feed with thousands of series")
                .startsWith("RESULT ok good=true");
    }

    @org.junit.jupiter.api.Test
    void countWithAnyByPartWalksFromDtstartAndExhaustsTheHeap() throws Exception {
        assertThat(runChild("FREQ=SECONDLY;COUNT=2000000000;BYMONTH=1,2,3,4,5,6,7,8,9,10,11,12",
                "20230101T000000Z", "2026-01-12", 7, 60))
                .as("COUNT disables ical4j's skip-ahead and 'BY' disables ours: every second since DTSTART is generated")
                .startsWith("RESULT ok good=true");
    }
}
