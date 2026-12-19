package dev.inkboard.transit.commute;

import dev.inkboard.transit.commute.LeaveInfo.Status;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.efa.EfaResponseParser;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static dev.inkboard.transit.TestSupport.BERLIN;
import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;

class LeaveAndBoardTest {

    static final Departure TRAIN = Departure.builder()
            .plannedTime(Instant.parse("2026-12-07T06:10:00Z"))
            .estimatedTime(Instant.parse("2026-12-07T06:12:00Z"))
            .lineNumber("MEX12").destination("Heilbronn Hauptbahnhof").platform("2").plannedPlatform("2")
            .build();

    @Nested
    class Leave {

        @Test
        void usesRealTimeMinusWalkingTime() {
            LeaveInfo l = LeaveInfo.compute(TRAIN, 7, Instant.parse("2026-12-07T06:00:00Z"));
            assertThat(l).isEqualTo(new LeaveInfo(Status.LEAVE_IN, 5));
        }

        @Test
        void usesPlannedTimeWithoutRealTime() {
            Departure planned = TRAIN.toBuilder().estimatedTime(null).build();
            assertThat(LeaveInfo.compute(planned, 7, Instant.parse("2026-12-07T06:00:00Z")).minutes()).isEqualTo(3);
        }

        @Test
        void floorsToWholeMinutes() {
            // must leave at 06:05:00; at 06:00:30 that is 4.5 min -> 4
            assertThat(LeaveInfo.compute(TRAIN, 7, Instant.parse("2026-12-07T06:00:30Z")).minutes()).isEqualTo(4);
            assertThat(LeaveInfo.compute(TRAIN, 7, Instant.parse("2026-12-07T06:04:59Z")).minutes()).isZero();
            assertThat(LeaveInfo.compute(TRAIN, 7, Instant.parse("2026-12-07T06:05:00Z")))
                    .isEqualTo(new LeaveInfo(Status.LEAVE_IN, 0));
        }

        @Test
        void negativeMeansMissed() {
            assertThat(LeaveInfo.compute(TRAIN, 7, Instant.parse("2026-12-07T06:05:01Z")))
                    .isEqualTo(new LeaveInfo(Status.MISSED, -1));
            assertThat(LeaveInfo.compute(TRAIN, 7, Instant.parse("2026-12-07T06:12:00Z")))
                    .as("departing right now, 7 min walk").isEqualTo(new LeaveInfo(Status.MISSED, -7));
            assertThat(LeaveInfo.compute(TRAIN, 0, Instant.parse("2026-12-07T06:12:00Z")))
                    .as("no walk, departing now").isEqualTo(new LeaveInfo(Status.LEAVE_IN, 0));
        }

        @Test
        void departedAndCancelled() {
            assertThat(LeaveInfo.compute(TRAIN, 7, Instant.parse("2026-12-07T06:12:01Z")).status())
                    .isEqualTo(Status.DEPARTED);
            Departure cancelled = TRAIN.toBuilder().cancelled(true).build();
            assertThat(LeaveInfo.compute(cancelled, 7, Instant.parse("2026-12-07T06:00:00Z")))
                    .isEqualTo(new LeaveInfo(Status.CANCELLED, 5));
            assertThat(LeaveInfo.compute(cancelled, 7, Instant.parse("2026-12-07T06:20:00Z")).status())
                    .isEqualTo(Status.DEPARTED);
        }

        @Test
        void acrossTheSpringDstChange() {
            // now 01:50 CET (00:50Z), departure 03:20 CEST (01:20Z): 30 real minutes, not 90
            Departure night = TRAIN.toBuilder().plannedTime(Instant.parse("2027-03-28T01:20:00Z"))
                    .estimatedTime(null).build();
            assertThat(LeaveInfo.compute(night, 10, Instant.parse("2027-03-28T00:50:00Z")).minutes()).isEqualTo(20);
        }
    }

    @Nested
    class Board {

        final List<Departure> lauffen = EfaResponseParser.parseDepartures(
                JsonValues.parseObject(fixture("efa/efa-bw-dm-lauffen-bahnhof-2026-12-06.json")), BERLIN);

        Commute towardsHeilbronn(int rows) {
            return new Commute("c", "Heilbronn", List.of("p1"), "efa-bw", "de:08125:1438",
                    new DepartureFilter(Set.of("MEX12", "MEX18"), Set.of(), Set.of(), Set.of(), Set.of("2")), 5, rows,
                    List.of(DisplayWindow.of(DisplayWindow.EVERY_DAY, "12:00", "15:00")), Duration.ZERO);
        }

        @Test
        void filteredSortedLimitedWithLeaveTimes() {
            List<CommuteBoard.Row> rows = CommuteBoard.rows(towardsHeilbronn(3), lauffen,
                    Instant.parse("2026-12-06T12:50:00Z"), false);
            assertThat(rows).extracting(r -> r.departure().label()).containsExactly("MEX12", "MEX18", "MEX12");
            assertThat(rows).extracting(r -> r.leave().minutes()).containsExactly(4L, 23L, 57L);
            assertThat(rows).allSatisfy(r -> assertThat(r.leave().status()).isEqualTo(Status.LEAVE_IN));
        }

        @Test
        void missedRowsAreHiddenUnlessRequested() {
            Instant now = Instant.parse("2026-12-06T12:55:00Z");
            assertThat(CommuteBoard.rows(towardsHeilbronn(3), lauffen, now, false))
                    .extracting(r -> r.departure().label()).containsExactly("MEX18", "MEX12", "MEX18");
            List<CommuteBoard.Row> withMissed = CommuteBoard.rows(towardsHeilbronn(3), lauffen, now, true);
            assertThat(withMissed.getFirst().leave()).isEqualTo(new LeaveInfo(Status.MISSED, -1));
        }

        @Test
        void departedRowsAreAlwaysDropped() {
            assertThat(CommuteBoard.rows(towardsHeilbronn(1), lauffen, Instant.parse("2026-12-06T13:00:00Z"), true))
                    .singleElement().satisfies(r -> assertThat(r.departure().label()).isEqualTo("MEX18"));
        }

        @Test
        void cancelledDeparturesAreKeptAndMarked() {
            List<Departure> cancelled = EfaResponseParser.parseDepartures(
                    JsonValues.parseObject(fixture("efa/efa-bw-dm-variant-cancelled.json")), BERLIN);
            Commute towardsStuttgart = new Commute("c2", "Stuttgart", List.of("p2"), "efa-bw", "de:08125:1438",
                    new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("3")), 5, 3,
                    List.of(DisplayWindow.of(DisplayWindow.EVERY_DAY, "12:00", "15:00")), Duration.ZERO);
            List<CommuteBoard.Row> rows = CommuteBoard.rows(towardsStuttgart, cancelled,
                    Instant.parse("2026-12-06T12:50:00Z"), false);
            assertThat(rows).hasSize(3);
            assertThat(rows.get(0).leave().status()).isEqualTo(Status.CANCELLED);
            assertThat(rows.get(1).leave().status()).isEqualTo(Status.CANCELLED);
            assertThat(rows.get(2).leave().status()).isEqualTo(Status.LEAVE_IN);
            // a cancelled train that could not be reached any more on foot is still shown as cancelled
            assertThat(CommuteBoard.rows(towardsStuttgart, cancelled, Instant.parse("2026-12-06T13:05:00Z"), false)
                    .getFirst().leave().status()).isEqualTo(Status.CANCELLED);
        }
    }
}
