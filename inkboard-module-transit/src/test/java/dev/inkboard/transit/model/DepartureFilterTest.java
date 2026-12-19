package dev.inkboard.transit.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DepartureFilterTest {

    static final Departure MEX12_HEILBRONN = Departure.builder()
            .plannedTime(Instant.parse("2026-12-07T05:45:00Z"))
            .lineName("R-Bahn MEX12").lineNumber("MEX12").product(ProductClass.REGIONAL_TRAIN)
            .destination("Heilbronn Hauptbahnhof").destinationId("5400026")
            .plannedPlatform("2").platform("2").stopPointId("de:08125:1438:3:2")
            .build();
    static final Departure BUS_664 = Departure.builder()
            .plannedTime(Instant.parse("2026-12-07T05:55:00Z"))
            .lineName("Bus 664").lineNumber("664").product(ProductClass.BUS)
            .destination("Brackenheim ZOB").platform("Hp2").plannedPlatform("Hp2")
            .stopPointId("de:08125:1438:2:Hp2")
            .build();
    static final Departure MEX18_TUEBINGEN_MOVED = Departure.builder()
            .plannedTime(Instant.parse("2026-12-07T05:40:00Z"))
            .lineNumber("MEX18").product(ProductClass.REGIONAL_TRAIN)
            .destination("Tübingen Hauptbahnhof").plannedPlatform("3").platform("2")
            .build();

    static DepartureFilter filter(Set<String> lines, Set<ProductClass> products, Set<String> dest,
                                  Set<String> destIds, Set<String> platforms) {
        return new DepartureFilter(lines, products, dest, destIds, platforms);
    }

    @Test
    void emptyFilterMatchesEverything() {
        assertThat(DepartureFilter.NONE.isEmpty()).isTrue();
        assertThat(DepartureFilter.NONE.matches(MEX12_HEILBRONN)).isTrue();
        assertThat(new DepartureFilter(null, null, null, null, null).matches(BUS_664)).isTrue();
        assertThat(filter(Set.of(" "), Set.of(), Set.of(""), Set.of(), Set.of()).isEmpty()).isTrue();
    }

    @Test
    void linesIgnoreCaseAndBlanks() {
        DepartureFilter f = filter(Set.of("mex 12", "664"), Set.of(), Set.of(), Set.of(), Set.of());
        assertThat(f.matches(MEX12_HEILBRONN)).isTrue();
        assertThat(f.matches(BUS_664)).isTrue();
        assertThat(f.matches(MEX18_TUEBINGEN_MOVED)).isFalse();
        assertThat(filter(Set.of("R-Bahn MEX12"), Set.of(), Set.of(), Set.of(), Set.of()).matches(MEX12_HEILBRONN))
                .as("full line name").isTrue();
        assertThat(filter(Set.of("MEX1"), Set.of(), Set.of(), Set.of(), Set.of()).matches(MEX12_HEILBRONN))
                .as("no prefix match").isFalse();
    }

    @Test
    void products() {
        DepartureFilter f = filter(Set.of(), Set.of(ProductClass.BUS), Set.of(), Set.of(), Set.of());
        assertThat(f.matches(BUS_664)).isTrue();
        assertThat(f.matches(MEX12_HEILBRONN)).isFalse();
    }

    @Test
    void destinationSubstringIsCaseAndUmlautInsensitive() {
        assertThat(filter(Set.of(), Set.of(), Set.of("heilbronn"), Set.of(), Set.of()).matches(MEX12_HEILBRONN))
                .isTrue();
        assertThat(filter(Set.of(), Set.of(), Set.of("Tuebingen"), Set.of(), Set.of()).matches(MEX18_TUEBINGEN_MOVED))
                .isTrue();
        assertThat(filter(Set.of(), Set.of(), Set.of("TÜBINGEN"), Set.of(), Set.of()).matches(MEX18_TUEBINGEN_MOVED))
                .isTrue();
        assertThat(filter(Set.of(), Set.of(), Set.of("Stuttgart"), Set.of(), Set.of()).matches(MEX12_HEILBRONN))
                .isFalse();
        Departure noDestination = MEX12_HEILBRONN.toBuilder().destination(null).destinationId(null).build();
        assertThat(filter(Set.of(), Set.of(), Set.of("Heilbronn"), Set.of(), Set.of()).matches(noDestination))
                .isFalse();
    }

    @Test
    void destinationStopIdsOrSubstring() {
        DepartureFilter f = filter(Set.of(), Set.of(), Set.of("Brackenheim"), Set.of("5400026"), Set.of());
        assertThat(f.matches(MEX12_HEILBRONN)).as("by id").isTrue();
        assertThat(f.matches(BUS_664)).as("by name").isTrue();
        assertThat(f.matches(MEX18_TUEBINGEN_MOVED)).isFalse();
    }

    @Test
    void platformMatchesCurrentPlannedOrStopPoint() {
        DepartureFilter p2 = filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("2"));
        assertThat(p2.matches(MEX12_HEILBRONN)).isTrue();
        assertThat(p2.matches(BUS_664)).isFalse();
        DepartureFilter p3 = filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("3"));
        assertThat(p3.matches(MEX18_TUEBINGEN_MOVED)).as("planned platform 3, moved to 2").isTrue();
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("hp2")).matches(BUS_664)).isTrue();
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("de:08125:1438:2:Hp2")).matches(BUS_664))
                .isTrue();
    }

    @Test
    void plannedPlatformDecidesAfterAPlatformChange() {
        DepartureFilter p2 = filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("2"));
        assertThat(p2.matches(MEX18_TUEBINGEN_MOVED)).as("planned 3, now 2: not on the platform-2 board").isFalse();
        Departure movedWithStopPoint = MEX18_TUEBINGEN_MOVED.toBuilder().stopPointId("de:08125:1438:3:2").build();
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("de:08125:1438:3:2"))
                .matches(movedWithStopPoint)).as("stop point follows the current platform").isFalse();
        assertThat(movedWithStopPoint.platformChanged()).as("marker still shown").isTrue();
        Departure onlyCurrent = MEX12_HEILBRONN.toBuilder().plannedPlatform(null).build();
        assertThat(p2.matches(onlyCurrent)).as("fallback without planned platform").isTrue();
    }

    @Test
    void stopPointIdFollowsThePlannedPlatformLikeTheShortForm() {
        Departure north = MEX12_HEILBRONN.toBuilder().platform("3").stopPointId("de:08125:1438:3:3").build();
        for (String p2 : new String[]{"2", "de:08125:1438:3:2"}) {
            assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(p2)).matches(north)).as(p2).isTrue();
        }
        for (String p3 : new String[]{"3", "de:08125:1438:3:3"}) {
            assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(p3)).matches(north)).as(p3).isFalse();
        }
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("de:08125:1438:2:2")).matches(north))
                .as("same platform number in another stop area (bus area)").isFalse();
        Departure onlyStopPoint = Departure.builder().plannedTime(Instant.EPOCH).stopPointId("de:08125:1438:2:Hp2")
                .build();
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("Hp2")).matches(onlyStopPoint))
                .as("no platform fields: last segment of the stop point id").isTrue();
        assertThat(DepartureFilter.PlatformKey.parse("de:08125:1438:3:2"))
                .isEqualTo(new DepartureFilter.PlatformKey("DE:08125:1438:3", "2"));
    }

    @Test
    void stopOrAreaIdMeansAnyPlatformBelowIt() {
        for (String any : new String[]{"de:08125:1438", "de:08125:1438:3"}) {
            DepartureFilter f = filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(any));
            assertThat(f.matches(MEX12_HEILBRONN)).as(any).isTrue();
        }
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("de:08125:1438:3")).matches(BUS_664))
                .as("other stop area").isFalse();
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("de:08125:14")).matches(MEX12_HEILBRONN))
                .as("prefix only on whole segments").isFalse();
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("de:08125:1438")).matches(MEX18_TUEBINGEN_MOVED))
                .as("no stop point id: the departure is on this stop's board").isTrue();
    }

    @Test
    void configuredPlatformsAreShortenedLikeProviderPlatforms() {
        for (String p : new String[]{"Gleis 2", "gleis2", "Gl. 2", "Platform 2"}) {
            assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(p)).matches(MEX12_HEILBRONN)).as(p)
                    .isTrue();
        }
        Departure vvsStyle = MEX12_HEILBRONN.toBuilder().plannedPlatform("Gleis 2").platform("Gleis 2").build();
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("2")).matches(vvsStyle)).isTrue();
        assertThat(filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("Bussteig Hp2")).matches(BUS_664)).isTrue();
    }

    @Test
    void viaMatchesDestinationOrStopsAhead() {
        DepartureFilter viaHeilbronn = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of("Heilbronn"));
        Departure mex18North = Departure.builder().plannedTime(Instant.EPOCH).lineNumber("MEX18")
                .destination("Osterburken").via(java.util.List.of("Heilbronn")).build();
        Departure mex18South = Departure.builder().plannedTime(Instant.EPOCH).lineNumber("MEX18")
                .destination("Tübingen Hauptbahnhof").via(java.util.List.of("Stuttgart")).build();
        Departure unknownVia = mex18North.toBuilder().via(null).build();
        assertThat(viaHeilbronn.matches(mex18North)).isTrue();
        assertThat(viaHeilbronn.matches(mex18South)).isFalse();
        assertThat(viaHeilbronn.matches(MEX12_HEILBRONN)).as("destination counts as well").isTrue();
        assertThat(viaHeilbronn.matches(unknownVia)).as("EFA-BW: via unknown").isFalse();
        assertThat(viaHeilbronn.isEmpty()).isFalse();
        // combined with the destination criterion: either may match
        DepartureFilter both = new DepartureFilter(Set.of(), Set.of(), Set.of("Tübingen"), Set.of(), Set.of(),
                Set.of("Heilbronn"));
        assertThat(both.matches(mex18North)).isTrue();
        assertThat(both.matches(mex18South)).isTrue();
        assertThat(both.matches(BUS_664)).isFalse();
    }

    @Test
    void criteriaAreCombinedWithAnd() {
        DepartureFilter f = filter(Set.of("MEX12", "MEX18"), Set.of(ProductClass.REGIONAL_TRAIN),
                Set.of("Heilbronn", "Osterburken"), Set.of(), Set.of("2"));
        assertThat(f.matches(MEX12_HEILBRONN)).isTrue();
        assertThat(f.matches(MEX18_TUEBINGEN_MOVED)).isFalse();
        assertThat(f.matches(BUS_664)).isFalse();
    }

    @Test
    void departureHelpers() {
        assertThat(MEX12_HEILBRONN.delayMinutes()).isNull();
        assertThat(MEX12_HEILBRONN.effectiveTime()).isEqualTo(MEX12_HEILBRONN.plannedTime());
        Departure early = MEX12_HEILBRONN.toBuilder()
                .estimatedTime(MEX12_HEILBRONN.plannedTime().minusSeconds(60)).build();
        assertThat(early.delayMinutes()).isEqualTo(-1);
        Departure delayedSeconds = MEX12_HEILBRONN.toBuilder()
                .estimatedTime(MEX12_HEILBRONN.plannedTime().plusSeconds(150)).build();
        assertThat(delayedSeconds.delayMinutes()).isEqualTo(2);
        assertThat(MEX18_TUEBINGEN_MOVED.platformChanged()).isTrue();
        assertThat(Departure.builder().plannedTime(Instant.EPOCH).build().label()).isEqualTo("?");
        assertThat(Departure.builder().plannedTime(Instant.EPOCH).productName("Bus").build().label()).isEqualTo("Bus");
        assertThat(MEX12_HEILBRONN.toString()).contains("MEX12");
    }
}
