package dev.inkboard.weather.warnings;

import static dev.inkboard.weather.warnings.WarningFixtures.warning;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class WarningMergerTest {

    @Test
    void theDemoFixtureIsDeduplicatedAndOrdered() {
        List<Warning> merged = WarningMerger.merge(WarningFixtures.parse(WarningFixtures.DEMO));
        // border duplicate of the gusts removed, the two frost warnings joined
        assertThat(merged).hasSize(7);
        assertThat(merged).extracting(Warning::rank).containsExactly(4, 3, 3, 2, 1, 1, 1);
        Warning frost = merged.stream().filter(w -> w.event().equals("FROST")).findFirst().orElseThrow();
        assertThat(frost.onset()).isEqualTo(Instant.parse("2026-12-08T17:00:00Z"));
        assertThat(frost.expires()).isEqualTo(Instant.parse("2026-12-09T08:00:00Z"));
        assertThat(frost.description()).as("texts of the newest message").contains("-4 °C");
        assertThat(merged.stream().filter(w -> w.event().equals("STURMBÖEN"))).hasSize(1);
    }

    @Test
    void sameIdentifierIsKeptOnce() {
        Warning a = warning("x", "FROST", 1, "2026-12-08T17:00:00Z", "2026-12-09T08:00:00Z");
        assertThat(WarningMerger.merge(List.of(a, a))).containsExactly(a);
    }

    @Test
    void touchingPeriodsAreJoinedOpenEndWins() {
        Warning a = warning("a", "STURMBÖEN", 2, "2026-12-08T08:00:00Z", "2026-12-08T12:00:00Z");
        Warning b = warning("b", "STURMBÖEN", 2, "2026-12-08T12:00:00Z", null);
        List<Warning> merged = WarningMerger.merge(List.of(b, a));
        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).onset()).isEqualTo(Instant.parse("2026-12-08T08:00:00Z"));
        assertThat(merged.get(0).expires()).isNull();
    }

    @Test
    void separatePeriodsOtherLevelsAndOtherEventsStaySeparate() {
        Warning morning = warning("a", "FROST", 1, "2026-12-08T00:00:00Z", "2026-12-08T08:00:00Z");
        Warning night = warning("b", "FROST", 1, "2026-12-08T18:00:00Z", "2026-12-09T08:00:00Z");
        Warning severe = warning("c", "FROST", 2, "2026-12-08T06:00:00Z", "2026-12-08T09:00:00Z");
        Warning fog = warning("d", "NEBEL", 1, "2026-12-08T06:00:00Z", "2026-12-08T09:00:00Z");
        assertThat(WarningMerger.merge(List.of(morning, night, severe, fog))).hasSize(4);
    }

    @Test
    void orderIsLevelThenOnsetThenEvent() {
        Warning late = warning("a", "FROST", 1, "2026-12-08T18:00:00Z", null);
        Warning early = warning("b", "NEBEL", 1, "2026-12-08T06:00:00Z", null);
        Warning sameTime = warning("c", "GLÄTTE", 1, "2026-12-08T06:00:00Z", null);
        Warning high = warning("d", "ORKANBÖEN", 3, "2026-12-09T06:00:00Z", null);
        assertThat(WarningMerger.merge(List.of(late, early, sameTime, high))).extracting(Warning::id)
                .containsExactly("d", "c", "b", "a");
    }

    @Test
    void expiredWarningsAreDroppedAtTheRenderClock() {
        WarningSet set = WarningFixtures.demoSet();
        assertThat(set.current(WarningFixtures.DEMO_NOW)).extracting(Warning::event).doesNotContain("NEBEL")
                .hasSize(6);
        assertThat(set.current(Instant.parse("2026-12-10T07:00:00Z"))).isEmpty();
        assertThat(set.areaName()).isEqualTo("Lauffen am Neckar");
    }

    @Test
    void aSplitPreliminaryInformationOfTheSameHazardIsStillMerged() {
        java.time.Instant sent = java.time.Instant.parse("2026-12-08T06:00:00Z");
        Warning first = new Warning("a", "40", "VORABINFORMATION UNWETTER", WarningGroup.RAIN, WarningKind.PRELIMINARY,
                1, "Amtliche VORABINFORMATION UNWETTER vor HEFTIGEM STARKREGEN", "", "", sent,
                java.time.Instant.parse("2026-12-09T10:00:00Z"), java.time.Instant.parse("2026-12-09T22:00:00Z"), "",
                null);
        Warning second = new Warning("b", "40", "VORABINFORMATION UNWETTER", WarningGroup.RAIN,
                WarningKind.PRELIMINARY, 1, "Amtliche VORABINFORMATION UNWETTER vor HEFTIGEM STARKREGEN", "", "",
                sent.plusSeconds(60), java.time.Instant.parse("2026-12-09T22:00:00Z"),
                java.time.Instant.parse("2026-12-10T06:00:00Z"), "", null);
        assertThat(WarningMerger.merge(java.util.List.of(first, second))).hasSize(1);
    }
}
