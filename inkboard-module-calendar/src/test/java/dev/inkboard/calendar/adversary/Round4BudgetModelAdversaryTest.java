package dev.inkboard.calendar.adversary;

import static dev.inkboard.calendar.adversary.RecurrenceBudgetBypassAdversaryTest.runChild;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Round 4: the work model "(periods walked + 2) x P" of {@code RecurrenceBudget} checked against
 * ical4j 4.5.0's real behavior. Every test runs in a child JVM with -Xmx256m and a 30 s cap; the
 * expected outcome is a finished expansion in a few seconds, with the good event of the same feed
 * kept (the bad series may become a FeedProblem).
 *
 * <ol>
 *   <li><b>Repeated BYDAY parts accumulate in ical4j, the budget sees only the last.</b>
 *       {@code Recur(String)} does {@code dayList.addAll(...)} for every {@code BYDAY=} token
 *       (Recur.java:374), while every other BY list is replaced. {@code RecurrenceBudget.parts}
 *       puts the parts into a HashMap, so the last {@code BYDAY=MO} wins and P is estimated at
 *       53 x 24 x 6 = 7,632. ical4j has 2,000 Mondays in its list: every period materializes
 *       2,000 x 53 x 24 x 6 = 15 million LocalDateTimes before {@code distinct()}. An 18 KB RRULE:
 *       OutOfMemoryError at -Xmx256m after 5 s (thrown from ical4j's ByHourRule inside
 *       {@code CalendarExpander.ruleDates}; {@code expandGroup} catches only RuntimeException).
 *       RFC 5545: a rule part MUST NOT occur more than once.</li>
 *   <li><b>BYSETPOS list length is not part of the per-period cost.</b> {@code BySetPosRule}
 *       loops over its whole list in every period, and {@code NumberList} keeps duplicates.
 *       {@code periodSetSize} ignores BYSETPOS ("only selects"), so
 *       {@code FREQ=DAILY;COUNT=100000;BYSETPOS=1,1,...} (20,000 entries, 40 KB) with DTSTART 1900
 *       is charged 46,000 (P = 1) but costs 46,000 x 20,000 list steps: 10 s CPU for one series.
 *       The payload budget admits about 40 such series (400 s).</li>
 *   <li><b>VTIMEZONE observance RRULEs bypass the budget completely.</b> A TZID that is no IANA,
 *       Windows or prefixed name is resolved through {@code TimeZoneResolver.rulesOf}, i.e. ical4j's
 *       {@code ZoneRulesBuilder}, which expands every observance RRULE from its DTSTART
 *       ({@code Observance.getLatestOnset} and {@code buildDSTTransitions}). ical4j's own guards
 *       (per-period product at most 1,000, 1,000 onsets) do not bound the periods walked:
 *       {@code FREQ=SECONDLY;BYWEEKNO=1} with DTSTART 1970-01-15 moves every second into week 1
 *       (before the seed, so nothing counts) and walks second by second for a year. Measured:
 *       one copy 15 s for a 600-byte feed; {@code BYWEEKNO=1,1,...} (50 copies) over 90 s. Nothing
 *       of {@code RecurrenceBudget} (allowlist, BYWEEKNO only with YEARLY, work) applies here.
 *       Expected: observance RRULEs go through the same check (or only YEARLY rules are accepted).</li>
 * </ol>
 */
class Round4BudgetModelAdversaryTest {

    private static final Pattern MS = Pattern.compile("ms=(\\d+)");

    private static void assertFinishedQuickly(String result, String why) {
        assertThat(result).as(why).startsWith("RESULT ok good=true");
        Matcher m = MS.matcher(result);
        assertThat(m.find()).isTrue();
        assertThat(Long.parseLong(m.group(1))).as(why + " (" + result + ")").isLessThan(5_000);
    }

    @Test
    void repeatedByDayPartsAccumulateInIcal4jButTheBudgetCountsOnlyTheLast() throws Exception {
        String rule = "FREQ=YEARLY;" + String.join(";", Collections.nCopies(2_000, "BYDAY=MO"))
                + ";BYHOUR=0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23;BYMINUTE=0,1,2,3,4,5";
        assertFinishedQuickly(runChild(rule, "20260101T090000Z", "2026-12-01", 7, 30),
                "ical4j appends every BYDAY= part; the budget must count all of them or reject repeated parts");
    }

    @Test
    void bySetPosListLengthIsNotChargedPerPeriod(@TempDir Path dir) throws Exception {
        String rule = "FREQ=DAILY;COUNT=100000;BYSETPOS=" + String.join(",", Collections.nCopies(20_000, "1"));
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n");
        for (int i = 0; i < 4; i++) {
            ics.append("BEGIN:VEVENT\r\nUID:setpos").append(i).append("\r\nDTSTART:19000101T090000Z\r\nRRULE:")
                    .append(rule).append("\r\nEND:VEVENT\r\n");
        }
        ics.append("BEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:20261201T100000Z\r\nEND:VEVENT\r\n")
                .append("END:VCALENDAR\r\n");
        Path file = Files.writeString(dir.resolve("setpos.ics"), ics);
        assertFinishedQuickly(runChild("--file", file.toString(), "2026-12-01", 7, 30),
                "BySetPosRule walks its whole (duplicate-keeping) list in every period");
    }

    /**
     * 4. <b>Parse memory is about 37x the body for short lines.</b> The 10 MiB body limit
     * ({@code HttpSettings.DEFAULT}) admits a feed of 1.5 million content lines {@code X-A:1}
     * inside one VEVENT. {@code ICalReader.read} keeps several full copies (upper-cased copy for the
     * BEGIN:VCALENDAR check, unfolded copy, a {@code List<String>} of every line, the re-joined text)
     * plus one {@code RawProperty} per line. Measured minimum heap: 384 MB (OutOfMemoryError at 256 MB
     * after 6.7 s); realistic 10 MiB Google export 128 MB, 4 MiB short-line feed 128 MB, 2 MiB 96 MB.
     */
    @Test
    void tenMebibyteFeedOfShortLinesExhaustsA256MegabyteHeap(@TempDir Path dir) throws Exception {
        int lines = (10 * 1024 * 1024 - 300) / 7;
        StringBuilder ics = new StringBuilder(10 * 1024 * 1024 + 1024)
                .append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:x\r\nDTSTART:20261202T100000Z\r\n");
        for (int i = 0; i < lines; i++) {
            ics.append("X-A:1\r\n");
        }
        ics.append("END:VEVENT\r\nBEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:20261201T100000Z\r\n")
                .append("END:VEVENT\r\nEND:VCALENDAR\r\n");
        assertThat(ics.length()).isLessThanOrEqualTo(10 * 1024 * 1024);
        Path file = Files.writeString(dir.resolve("short-lines.ics"), ics);
        assertThat(runChild("--file", file.toString(), "2026-12-01", 7, 60))
                .as("a body within the 10 MiB limit must not need more than a 256 MB heap")
                .startsWith("RESULT ok good=true");
    }

    @Test
    void vtimezoneObservanceRulesAreExpandedByIcal4jWithoutAnyBudget(@TempDir Path dir) throws Exception {
        String weeks = String.join(",", Collections.nCopies(50, "1"));
        String ics = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Adversary//EN\r\n"
                + "BEGIN:VTIMEZONE\r\nTZID:Custom Zone\r\n"
                + "BEGIN:STANDARD\r\nDTSTART:19700115T000000\r\nTZOFFSETFROM:+0200\r\nTZOFFSETTO:+0100\r\n"
                + "RRULE:FREQ=SECONDLY;BYWEEKNO=" + weeks + "\r\nEND:STANDARD\r\n"
                + "BEGIN:DAYLIGHT\r\nDTSTART:19700329T020000\r\nTZOFFSETFROM:+0100\r\nTZOFFSETTO:+0200\r\n"
                + "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU\r\nEND:DAYLIGHT\r\nEND:VTIMEZONE\r\n"
                + "BEGIN:VEVENT\r\nUID:tz-user\r\nSUMMARY:x\r\nDTSTART;TZID=Custom Zone:20261202T100000\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:20261201T100000Z\r\nEND:VEVENT\r\n"
                + "END:VCALENDAR\r\n";
        Path file = Files.writeString(dir.resolve("vtimezone.ics"), ics);
        assertFinishedQuickly(runChild("--file", file.toString(), "2026-12-01", 7, 30),
                "TimeZoneResolver.rulesOf hands untrusted observance RRULEs to ical4j's ZoneRulesBuilder");
    }
}
