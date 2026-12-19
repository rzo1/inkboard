package dev.inkboard.waste.adversary;

import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.inkboard.waste.ical.PickupExpander;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/**
 * Adversary round 2 (waste): the round-1 "CPU bound of the parse gate" fix (no expansion for series starting more
 * than 30 years before the window) does not bound the cost. The cost is per candidate day inside the expanded
 * period, not the age of the series: a feed of ordinary-looking, current events, each
 * {@code DTSTART;VALUE=DATE:20260101} + {@code RRULE:FREQ=YEARLY;BYDAY=MO,TU,WE,TH,FR,SA,SU}, is accepted by
 * RecurrenceRule and costs about 8 ms per event: measured 44 s for 5000 events (630 KB, inside the 2 MiB / 5000
 * event limits), and 54 s with DTSTART 1997 plus BYSETPOS (below the 30-year guard). All other expansions and
 * "Test connection" are BUSY meanwhile, on every refresh. 1500 such events (same SUMMARY, so the MAX_PICKUPS cap
 * never stops the loop) take about 13.7 s; a bounded expansion
 * (per-feed time/candidate budget) should finish this feed in well under 3 s.
 */
class WasteParseCpuAdversaryTest {

    @Test
    void aFeedOfCurrentDailyLikeYearlyRulesIsExpandedWithinABoundedTime() {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Adversary//EN\r\n");
        for (int i = 0; i < 1500; i++) {
            ics.append("BEGIN:VEVENT\r\nUID:e").append(i).append("\r\nDTSTART;VALUE=DATE:20260101\r\n")
                    .append("RRULE:FREQ=YEARLY;BYDAY=MO,TU,WE,TH,FR,SA,SU\r\nSUMMARY:Restmüll")
                    .append("\r\nEND:VEVENT\r\n");
        }
        ics.append("END:VCALENDAR\r\n");
        LocalDate from = LocalDate.of(2026, 12, 12);
        assertTimeoutPreemptively(Duration.ofSeconds(3),
                () -> PickupExpander.parse(ics.toString(), from, from.plusDays(407), ZoneId.of("Europe/Berlin")),
                "expansion of 1500 yearly-by-every-weekday events must be bounded");
    }
}
