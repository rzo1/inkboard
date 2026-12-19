package dev.inkboard.transit.refresh;

import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.refresh.RefreshSuggestion.Mode;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static dev.inkboard.transit.TestSupport.BERLIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshAdvisorTest {

    static Instant at(String local) {
        return LocalDateTime.parse(local).atZone(BERLIN).toInstant();
    }

    static Commute commute(String id, Duration lead, DisplayWindow... windows) {
        return new Commute(id, id, List.of(), "efa-bw", "de:08125:1438", null, 5, 4, List.of(windows), lead);
    }

    final Commute morning = commute("m", Duration.ofMinutes(15),
            DisplayWindow.of(DisplayWindow.WORKDAYS, "06:30", "08:00"));
    final Commute noon = commute("n", Duration.ZERO, DisplayWindow.of(DisplayWindow.WORKDAYS, "12:30", "13:30"));

    RefreshSuggestion suggest(String local, Commute... commutes) {
        return RefreshAdvisor.suggest(List.of(commutes), at(local), BERLIN, RefreshPolicy.DEFAULT);
    }

    @Test
    void noCommutesMeansIdle() {
        RefreshSuggestion s = suggest("2026-12-07T07:00:00");
        assertThat(s.mode()).isEqualTo(Mode.IDLE);
        assertThat(s.interval()).isEqualTo(Duration.ofMinutes(60));
        assertThat(s.nextWakeUp()).isEqualTo(at("2026-12-07T08:00:00"));
    }

    @Test
    void insideAWindowRefreshEveryThreeMinutes() {
        RefreshSuggestion s = suggest("2026-12-07T07:00:00", morning, noon);
        assertThat(s.mode()).isEqualTo(Mode.IN_WINDOW);
        assertThat(s.interval()).isEqualTo(Duration.ofMinutes(3));
        assertThat(s.nextWakeUp()).isEqualTo(at("2026-12-07T07:03:00"));
    }

    @Test
    void wakeUpExactlyAtTheWindowEndButNotTooEarly() {
        assertThat(suggest("2026-12-07T07:58:00", morning).nextWakeUp()).isEqualTo(at("2026-12-07T08:00:00"));
        RefreshSuggestion s = suggest("2026-12-07T07:59:40", morning);
        assertThat(s.interval()).as("clamped to the minimum").isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void leadTimeRefreshesLikeAWindow() {
        RefreshSuggestion s = suggest("2026-12-07T06:20:00", morning);
        assertThat(s.mode()).isEqualTo(Mode.LEAD_TIME);
        assertThat(s.interval()).isEqualTo(Duration.ofMinutes(3));
    }

    @Test
    void outsideWakeUpAtTheStartOfTheLeadTime() {
        RefreshSuggestion s = suggest("2026-12-07T05:45:00", morning);
        assertThat(s.mode()).isEqualTo(Mode.IDLE);
        assertThat(s.nextWakeUp()).isEqualTo(at("2026-12-07T06:15:00"));
        assertThat(s.interval()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void longOutsideAtNightAndOnWeekends() {
        RefreshSuggestion night = suggest("2026-12-07T22:00:00", morning, noon);
        assertThat(night.mode()).isEqualTo(Mode.IDLE);
        assertThat(night.interval()).isEqualTo(Duration.ofMinutes(60));
        RefreshSuggestion sunday = suggest("2026-12-13T12:00:00", morning, noon);
        assertThat(sunday.interval()).isEqualTo(Duration.ofMinutes(60));
    }

    @Test
    void anyActiveCommuteWins() {
        assertThat(suggest("2026-12-07T12:45:00", morning, noon).mode()).isEqualTo(Mode.IN_WINDOW);
        // in the morning lead time of one commute, no other active
        assertThat(suggest("2026-12-07T06:16:00", noon, morning).mode()).isEqualTo(Mode.LEAD_TIME);
    }

    @Test
    void customPolicyAndValidation() {
        RefreshPolicy p = new RefreshPolicy(Duration.ofMinutes(2), Duration.ofHours(3), Duration.ofSeconds(30));
        RefreshSuggestion s = RefreshAdvisor.suggest(List.of(morning), at("2026-12-07T09:00:00"), BERLIN, p);
        assertThat(s.interval()).isEqualTo(Duration.ofHours(3));
        RefreshSuggestion inside = RefreshAdvisor.suggest(List.of(morning), at("2026-12-07T07:00:00"), BERLIN, p);
        assertThat(inside.interval()).isEqualTo(Duration.ofMinutes(2));
        assertThat(RefreshAdvisor.suggest(List.of(), at("2026-12-07T07:00:00"), BERLIN, null).interval())
                .isEqualTo(RefreshPolicy.DEFAULT.outsideWindow());
        assertThatThrownBy(() -> new RefreshPolicy(Duration.ofSeconds(10), Duration.ofHours(1), Duration.ofSeconds(30)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RefreshPolicy(Duration.ofMinutes(10), Duration.ofMinutes(5), Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RefreshPolicy(Duration.ofMinutes(3), Duration.ofHours(1), Duration.ofMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dstNightIsHandled() {
        // Sunday 2027-03-28 is the spring change; Monday window 06:30 CEST, lead 15 min -> 04:15Z
        RefreshSuggestion s = RefreshAdvisor.suggest(List.of(morning), Instant.parse("2027-03-29T03:30:00Z"), BERLIN,
                RefreshPolicy.DEFAULT);
        assertThat(s.nextWakeUp()).isEqualTo(Instant.parse("2027-03-29T04:15:00Z"));
    }
}
