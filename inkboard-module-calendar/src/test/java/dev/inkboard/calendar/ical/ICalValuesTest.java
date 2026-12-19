package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.calendar.ical.ICalValues.NominalDuration;
import dev.inkboard.calendar.model.FeedProblem;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ICalValuesTest {

    private final List<FeedProblem> problems = new ArrayList<>();
    private final TimeZoneResolver zones = new TimeZoneResolver(Map.of(), ZoneId.of("Europe/Berlin"), "src", problems);

    private static RawProperty prop(String name, String value, String... params) {
        Map<String, String> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) {
            map.put(params[i], params[i + 1]);
        }
        return new RawProperty(name, map, value);
    }

    @Test
    void parsesDateDateTimeUtcAndFloating() {
        assertThat(ICalValues.parse(prop("DTSTART", "20261224", "VALUE", "DATE"), zones))
                .isEqualTo(new ICalTime.DateValue(LocalDate.of(2026, 12, 24)));
        assertThat(ICalValues.parse(prop("DTSTART", "20261224"), zones))
                .isInstanceOf(ICalTime.DateValue.class);

        ICalTime.DateTimeValue utc = (ICalTime.DateTimeValue) ICalValues.parse(prop("DTSTART", "20261224T170000Z"), zones);
        assertThat(utc.instant()).isEqualTo(Instant.parse("2026-12-24T17:00:00Z"));
        assertThat(utc.floating()).isFalse();

        ICalTime.DateTimeValue zoned = (ICalTime.DateTimeValue) ICalValues.parse(
                prop("DTSTART", "20261224T170000", "TZID", "America/New_York"), zones);
        assertThat(zoned.instant()).isEqualTo(Instant.parse("2026-12-24T22:00:00Z"));

        ICalTime.DateTimeValue floating = (ICalTime.DateTimeValue) ICalValues.parse(prop("DTSTART", "20261224T170000"), zones);
        assertThat(floating.floating()).isTrue();
        assertThat(floating.instant()).isEqualTo(Instant.parse("2026-12-24T16:00:00Z"));
    }

    @Test
    void toleratesCommonSloppiness() {
        // missing seconds, lowercase z, date-time with VALUE=DATE, 24:00, leap second
        assertThat(((ICalTime.DateTimeValue) ICalValues.parse(prop("DTSTART", "20261224T1700"), zones)).local())
                .isEqualTo(LocalDateTime.of(2026, 12, 24, 17, 0));
        assertThat(((ICalTime.DateTimeValue) ICalValues.parse(prop("DTSTART", "20261224T170000z"), zones)).zone())
                .isEqualTo(ResolvedZone.UTC);
        assertThat(ICalValues.parse(prop("DTSTART", "20261224T000000", "VALUE", "DATE"), zones))
                .isEqualTo(new ICalTime.DateValue(LocalDate.of(2026, 12, 24)));
        assertThat(((ICalTime.DateTimeValue) ICalValues.parse(prop("DTEND", "20261224T240000"), zones)).local())
                .isEqualTo(LocalDateTime.of(2026, 12, 25, 0, 0));
        assertThat(((ICalTime.DateTimeValue) ICalValues.parse(prop("DTEND", "20261231T235960Z"), zones)).local())
                .isEqualTo(LocalDateTime.of(2026, 12, 31, 23, 59, 59));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-24", "garbage", "", "20261332", "20260230T100000", "20261224T250000"})
    void rejectsInvalidDates(String value) {
        assertThatThrownBy(() -> ICalValues.parse(prop("DTSTART", value), zones))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DTSTART");
    }

    @Test
    void parsesListsAndPeriods() {
        assertThat(ICalValues.parseList(prop("EXDATE", "20261201T100000Z, 20261202T100000Z"), zones)).hasSize(2);
        assertThat(ICalValues.parseList(prop("RDATE", "20261201T100000Z/PT1H,20261203T100000Z/20261203T120000Z",
                "VALUE", "PERIOD"), zones))
                .extracting(t -> ((ICalTime.DateTimeValue) t).instant())
                .containsExactly(Instant.parse("2026-12-01T10:00:00Z"), Instant.parse("2026-12-03T10:00:00Z"));
    }

    @Test
    void parsesDurations() {
        assertThat(ICalValues.parseDuration("PT1H30M")).isEqualTo(new NominalDuration(0, Duration.ofMinutes(90)));
        assertThat(ICalValues.parseDuration("P1D")).isEqualTo(new NominalDuration(1, Duration.ZERO));
        assertThat(ICalValues.parseDuration("P2W")).isEqualTo(new NominalDuration(14, Duration.ZERO));
        assertThat(ICalValues.parseDuration("+P1DT2H")).isEqualTo(new NominalDuration(1, Duration.ofHours(2)));
        assertThat(ICalValues.parseDuration("-PT15M").isNegative()).isTrue();
        assertThat(ICalValues.parseDuration("PT0S")).isEqualTo(NominalDuration.ZERO);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "P", "PT", "1H", "PT1X", "P1DT", "soon", "P99999999999999999999D"})
    void rejectsInvalidDurations(String value) {
        assertThatThrownBy(() -> ICalValues.parseDuration(value)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unescapesTextToASingleLine() {
        assertThat(ICalValues.singleLineText("A\\, B\\; C\\\\D\\nE\\NF", 100)).isEqualTo("A, B; C\\D E F");
        assertThat(ICalValues.singleLineText("  Größe\r\n\tMüßiggang  ", 100)).isEqualTo("Größe Müßiggang");
        assertThat(ICalValues.singleLineText(null, 10)).isEmpty();
        assertThat(ICalValues.singleLineText("ends with backslash\\", 100)).isEqualTo("ends with backslash\\");
    }

    @Test
    void cutsByCodePointsWithoutSplittingSurrogates() {
        String emoji = "🎄"; // Christmas tree, two chars, one code point
        String text = (emoji + "x").repeat(10);

        String cut = ICalValues.singleLineText(text, 5);

        assertThat(cut.codePointCount(0, cut.length())).isEqualTo(5);
        assertThat(cut).isEqualTo(emoji + "x" + emoji + "x" + "…");
        assertThat(ICalValues.singleLineText("exactly5", 8)).isEqualTo("exactly5");
    }
}
