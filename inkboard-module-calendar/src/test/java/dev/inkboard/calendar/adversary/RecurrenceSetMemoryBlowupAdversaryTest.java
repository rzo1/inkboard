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
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * [MAJOR] One VEVENT of about 600 bytes with a {@code FREQ=YEARLY} rule whose BYxxx lists multiply
 * to 31.6 million candidates per year (12 months x 31 days x 24 h x 60 min x 60 s) makes ical4j
 * materialize the whole yearly set before {@code CANDIDATE_LIMIT} applies. The expander does not
 * skip YEARLY/MONTHLY series and does not bound the size of a period's candidate set, so the JVM
 * runs out of heap: {@code OutOfMemoryError} at -Xmx256m, 512m and 2g; only 4g survives (8 s CPU).
 * The error escapes {@code CalendarExpander.expand} ("never throws for content problems") and, in
 * the server, any other thread allocating at that moment fails too. A subscribed third-party ICS
 * feed is untrusted input, so a single feed can take the whole Inkboard container down.
 * {@code FREQ=MONTHLY} with BYMONTHDAY/BYHOUR/BYMINUTE/BYSECOND (2.7 M per month) and a DTSTART in
 * 1970 also dies at -Xmx256m.
 *
 * <p>The expansion runs in a child JVM with -Xmx256m so the OOM cannot destabilize this test run.
 *
 * <p>Expected: the series is rejected or capped before ical4j builds a period's candidate set
 * (e.g. product of BY list sizes over a bound) and reported as a {@code FeedProblem}; the other
 * event of the feed is kept; heap stays small.
 */
class RecurrenceSetMemoryBlowupAdversaryTest {

    private static String seq(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(Integer::toString).collect(Collectors.joining(","));
    }

    static String feed(String rule, String dtstart) {
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Adversary//EN\r\n"
                + "BEGIN:VEVENT\r\nUID:bomb\r\nSUMMARY:Bomb\r\nDTSTART:" + dtstart + "\r\nRRULE:" + rule + "\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:20261203T100000Z\r\nEND:VEVENT\r\n"
                + "END:VCALENDAR\r\n";
    }

    static final String YEARLY = "FREQ=YEARLY;BYMONTH=" + seq(1, 12) + ";BYMONTHDAY=" + seq(1, 31)
            + ";BYHOUR=" + seq(0, 23) + ";BYMINUTE=" + seq(0, 59) + ";BYSECOND=" + seq(0, 59);
    static final String MONTHLY = "FREQ=MONTHLY;BYMONTHDAY=" + seq(1, 31) + ";BYHOUR=" + seq(0, 23)
            + ";BYMINUTE=" + seq(0, 59) + ";BYSECOND=" + seq(0, 59);

    /** Entry point of the child JVM: prints the outcome on stdout. */
    public static void main(String[] args) {
        String rule = args[0].equals("yearly") ? YEARLY : MONTHLY;
        ExpansionWindow window = ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, ZoneId.of("Europe/Berlin"));
        try {
            CalendarSnapshot snapshot = CalendarExpander.expand("cal", feed(rule, args[1]), window,
                    Instant.parse("2026-12-01T00:00:00Z"));
            boolean good = snapshot.events().stream().anyMatch(e -> e.uid().equals("good"));
            System.out.println("RESULT ok good=" + good + " problems=" + snapshot.problems().size());
        } catch (Throwable t) {
            System.out.println("RESULT thrown " + t);
        }
    }

    private static String runChild(String kind, String dtstart) throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process process = new ProcessBuilder(List.of(java.toString(), "-Xmx256m", "-XX:+UseSerialGC",
                "-cp", System.getProperty("java.class.path"),
                RecurrenceSetMemoryBlowupAdversaryTest.class.getName(), kind, dtstart))
                .redirectErrorStream(true)
                .start();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return "RESULT timeout";
        }
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return out.lines().filter(l -> l.startsWith("RESULT")).findFirst().orElse("RESULT none: " + out);
    }

    @Test
    void yearlyRuleWithHugeByListsDoesNotExhaustTheHeap() throws Exception {
        assertThat(runChild("yearly", "20261201T000000Z"))
                .as("expansion must finish with a FeedProblem instead of OutOfMemoryError")
                .startsWith("RESULT ok good=true");
    }

    @Test
    void monthlyRuleWithHugeByListsSince1970DoesNotExhaustTheHeap() throws Exception {
        assertThat(runChild("monthly", "19700101T000000Z"))
                .as("expansion must finish with a FeedProblem instead of OutOfMemoryError")
                .startsWith("RESULT ok good=true");
    }
}
