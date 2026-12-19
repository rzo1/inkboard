package dev.inkboard.waste.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.waste.type.WasteType;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class HighlightTest {

    private static final LocalTime EVENING = LocalTime.of(15, 0);
    private static final LocalTime MORNING = LocalTime.of(9, 0);
    private static final LocalDate PICKUP = LocalDate.of(2026, 12, 22);
    private static final List<UpcomingPickups.Day> DAYS = List.of(new UpcomingPickups.Day(PICKUP,
            List.of(new UpcomingPickups.Item(WasteType.PACKAGING, "Gelber Sack"))));

    private static Optional<Highlight> at(String localDateTime) {
        return Highlight.at(DAYS, LocalDateTime.parse(localDateTime), EVENING, MORNING);
    }

    @Test
    void eveningBeforeFromTheConfiguredTimeUntilMidnight() {
        assertThat(at("2026-12-21T14:59")).isEmpty();
        assertThat(at("2026-12-21T15:00")).get().extracting(Highlight::when).isEqualTo(Highlight.When.EVENING);
        assertThat(at("2026-12-21T23:59")).get().extracting(Highlight::when).isEqualTo(Highlight.When.EVENING);
    }

    @Test
    void pickupMorningUntilTheConfiguredTime() {
        assertThat(at("2026-12-22T00:00")).get().extracting(Highlight::when).isEqualTo(Highlight.When.MORNING);
        assertThat(at("2026-12-22T08:59")).get().extracting(Highlight::when).isEqualTo(Highlight.When.MORNING);
        assertThat(at("2026-12-22T09:00")).isEmpty();
        assertThat(at("2026-12-20T20:00")).isEmpty();
    }

    @Test
    void midnightAsMorningEndMeansNoMorningPart() {
        assertThat(Highlight.at(DAYS, LocalDateTime.parse("2026-12-22T00:00"), EVENING, LocalTime.MIDNIGHT)).isEmpty();
    }

    @Test
    void dstUsesTheLocalWallTime() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        List<UpcomingPickups.Day> spring = List.of(new UpcomingPickups.Day(LocalDate.of(2026, 3, 29),
                List.of(new UpcomingPickups.Item(WasteType.RESIDUAL, "Restmüll"))));
        // the morning end 02:30 lies in the gap: the window closes at the first instant after it (03:00 CEST)
        LocalTime inGap = LocalTime.of(2, 30);
        ZonedDateTime beforeGap = ZonedDateTime.of(LocalDateTime.parse("2026-03-29T01:59:59"), berlin);
        assertThat(Highlight.at(spring, beforeGap.toLocalDateTime(), EVENING, inGap)).isPresent();
        ZonedDateTime afterGap = beforeGap.plusSeconds(1);
        assertThat(afterGap.toLocalTime()).isEqualTo(LocalTime.of(3, 0));
        assertThat(Highlight.at(spring, afterGap.toLocalDateTime(), EVENING, inGap)).isEmpty();

        // autumn: the repeated hour 02:00-03:00 is inside a 03:00 window in both passes
        List<UpcomingPickups.Day> autumn = List.of(new UpcomingPickups.Day(LocalDate.of(2026, 10, 25),
                List.of(new UpcomingPickups.Item(WasteType.PAPER, "Papier"))));
        ZonedDateTime first = ZonedDateTime.ofLocal(LocalDateTime.parse("2026-10-25T02:30"), berlin, null);
        ZonedDateTime second = first.withLaterOffsetAtOverlap();
        assertThat(first).isNotEqualTo(second);
        assertThat(Highlight.at(autumn, first.toLocalDateTime(), EVENING, LocalTime.of(3, 0))).isPresent();
        assertThat(Highlight.at(autumn, second.toLocalDateTime(), EVENING, LocalTime.of(3, 0))).isPresent();
    }

    @Test
    void theNearestDayWins() {
        List<UpcomingPickups.Day> days = List.of(
                new UpcomingPickups.Day(PICKUP, List.of(new UpcomingPickups.Item(WasteType.PAPER, "Papier"))),
                new UpcomingPickups.Day(PICKUP.plusDays(1),
                        List.of(new UpcomingPickups.Item(WasteType.GLASS, "Glas"))));
        // morning of the 22nd: the 22nd (morning), not the evening before the 23rd
        assertThat(Highlight.at(days, LocalDateTime.parse("2026-12-22T07:00"), LocalTime.of(6, 0), MORNING))
                .get().extracting(highlight -> highlight.day().date()).isEqualTo(PICKUP);
        // afternoon of the 22nd: the evening before the 23rd
        assertThat(Highlight.at(days, LocalDateTime.parse("2026-12-22T16:00"), EVENING, MORNING))
                .get().extracting(highlight -> highlight.day().date()).isEqualTo(PICKUP.plusDays(1));
    }

    /** Hazardous waste and "Sonstiges" are not put out: the banner keeps only the kerbside items of a mixed day. */
    @Test
    void onlyKerbsideItemsArePutOut() {
        List<UpcomingPickups.Day> mixed = List.of(new UpcomingPickups.Day(PICKUP, List.of(
                new UpcomingPickups.Item(WasteType.RESIDUAL, "Restmüll"),
                new UpcomingPickups.Item(WasteType.HAZARDOUS, "Schadstoffe"),
                new UpcomingPickups.Item(WasteType.OTHER, "Wertstoffhof geöffnet"))));
        assertThat(Highlight.at(mixed, LocalDateTime.parse("2026-12-21T18:00"), EVENING, MORNING)).get()
                .extracting(highlight -> highlight.day().labels()).isEqualTo("Restmüll");
        List<UpcomingPickups.Day> nothingToPutOut = List.of(
                new UpcomingPickups.Day(PICKUP, List.of(new UpcomingPickups.Item(WasteType.HAZARDOUS, "Schadstoffe"))),
                new UpcomingPickups.Day(PICKUP.plusDays(1),
                        List.of(new UpcomingPickups.Item(WasteType.GLASS, "Glas"))));
        assertThat(Highlight.at(nothingToPutOut, LocalDateTime.parse("2026-12-21T18:00"), EVENING, MORNING)).isEmpty();
        assertThat(Highlight.at(nothingToPutOut, LocalDateTime.parse("2026-12-22T07:00"), EVENING, MORNING)).isEmpty();
        assertThat(Highlight.at(nothingToPutOut, LocalDateTime.parse("2026-12-22T18:00"), EVENING, MORNING)).get()
                .extracting(highlight -> highlight.day().labels()).isEqualTo("Glas");
    }
}
