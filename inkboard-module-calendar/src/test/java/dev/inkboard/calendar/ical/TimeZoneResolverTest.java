package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.model.FeedProblem;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TimeZoneResolverTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private final List<FeedProblem> problems = new ArrayList<>();

    private TimeZoneResolver resolver(Map<String, RawComponent> vtimezones) {
        return new TimeZoneResolver(vtimezones, BERLIN, "src", problems);
    }

    @Test
    void everyWindowsZoneMapsToAZoneTheJdkKnows() {
        assertThat(WindowsZones.table()).hasSizeGreaterThan(130);
        WindowsZones.table().forEach((windows, iana) ->
                assertThat(ZoneId.getAvailableZoneIds()).as(windows).contains(iana));
    }

    @ParameterizedTest
    @CsvSource({
            "W. Europe Standard Time, Europe/Berlin",
            "w. europe standard time, Europe/Berlin",
            "Romance Standard Time, Europe/Paris",
            "GMT Standard Time, Europe/London",
            "Eastern Standard Time, America/New_York",
            "Pacific Standard Time, America/Los_Angeles",
            "Tokyo Standard Time, Asia/Tokyo",
            "UTC, Etc/UTC"
    })
    void windowsNamesAreMapped(String windows, String iana) {
        assertThat(WindowsZones.lookup(windows)).contains(ZoneId.of(iana));
    }

    @ParameterizedTest
    @CsvSource({
            "Europe/Berlin, 2026-07-01T10:00, 2026-07-01T08:00:00Z",
            "W. Europe Standard Time, 2026-07-01T10:00, 2026-07-01T08:00:00Z",
            "/mozilla.org/20050126_1/Europe/Berlin, 2026-07-01T10:00, 2026-07-01T08:00:00Z",
            "/softwarestudio.org/Olson_20011030_5/America/New_York, 2026-07-01T10:00, 2026-07-01T14:00:00Z",
            "/citadel.org/20190914_1/America/Argentina/Buenos_Aires, 2026-07-01T10:00, 2026-07-01T13:00:00Z",
            "GMT, 2026-07-01T10:00, 2026-07-01T10:00:00Z"
    })
    void namesAreResolvedWithoutVtimezone(String tzid, String local, String expected) {
        ResolvedZone zone = resolver(Map.of()).resolve(tzid);

        assertThat(zone.toInstant(LocalDateTime.parse(local))).isEqualTo(Instant.parse(expected));
        assertThat(problems).isEmpty();
    }

    @Test
    void vtimezoneWithIanaLocationIsUsedForUnknownNames() {
        RawComponent tz = new RawComponent("VTIMEZONE", List.of(
                new RawProperty("TZID", Map.of(), "Berlin, Germany"),
                new RawProperty("X-LIC-LOCATION", Map.of(), "Europe/Berlin")), List.of());

        ResolvedZone zone = resolver(Map.of("Berlin, Germany", tz)).resolve("Berlin, Germany");

        assertThat(zone.toInstant(LocalDateTime.parse("2026-01-01T10:00"))).isEqualTo(Instant.parse("2026-01-01T09:00:00Z"));
        assertThat(zone.id()).isEqualTo("Berlin, Germany");
    }

    @Test
    void brokenVtimezoneFallsBackToTheFloatingZoneWithAProblem() {
        RawComponent broken = new RawComponent("VTIMEZONE", List.of(new RawProperty("TZID", Map.of(), "Broken")),
                List.of(new RawComponent("STANDARD", List.of(new RawProperty("TZOFFSETTO", Map.of(), "nonsense")),
                        List.of())));

        TimeZoneResolver resolver = resolver(Map.of("Broken", broken));
        ResolvedZone zone = resolver.resolve("Broken");
        resolver.resolve("Broken");

        assertThat(zone).isEqualTo(resolver.floating());
        assertThat(problems).singleElement().extracting(FeedProblem::message).asString().contains("Broken");
    }

    @Test
    void gapsMoveForwardAndOverlapsTakeTheEarlierOffset() {
        ResolvedZone berlin = ResolvedZone.of(BERLIN);

        assertThat(berlin.toInstant(LocalDateTime.parse("2027-03-28T02:30"))).isEqualTo(Instant.parse("2027-03-28T01:30:00Z"));
        assertThat(berlin.toInstant(LocalDateTime.parse("2026-10-25T02:30"))).isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        assertThat(berlin.toLocal(Instant.parse("2026-10-25T01:30:00Z"))).isEqualTo(LocalDateTime.parse("2026-10-25T02:30"));
    }
}
