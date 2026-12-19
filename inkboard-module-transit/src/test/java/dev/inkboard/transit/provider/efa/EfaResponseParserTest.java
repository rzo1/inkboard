package dev.inkboard.transit.provider.efa;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.GeoPoint;
import dev.inkboard.transit.model.ProductClass;
import dev.inkboard.transit.model.Remark;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.TransitProviderException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import dev.inkboard.transit.model.DepartureFilter;
import jakarta.json.JsonObject;

import static dev.inkboard.transit.TestSupport.BERLIN;
import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EfaResponseParserTest {

    static List<Departure> departures(String file) {
        return EfaResponseParser.parseDepartures(JsonValues.parseObject(fixture("efa/" + file)), BERLIN);
    }

    @Test
    void anAbsurdEstimatedTimeIsIgnoredInsteadOfBreakingTheBoard() {
        List<Departure> parsed = EfaResponseParser.parseDepartures(JsonValues.parseObject(
                "{\"version\":\"1\",\"stopEvents\":[{\"departureTimePlanned\":\"2026-12-07T06:30:00Z\","
                        + "\"departureTimeEstimated\":\"+999999-12-07T06:30:00Z\",\"transportation\":{\"number\":\"MEX12\"}},"
                        + "{\"departureTimePlanned\":\"2026-12-07T06:40:00Z\","
                        + "\"departureTimeEstimated\":\"2026-12-07T06:47:00Z\",\"transportation\":{\"number\":\"MEX18\"}}]}"),
                BERLIN);

        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(0).estimatedTime()).isNull();
        assertThat(parsed.get(0).delayMinutes()).isNull();
        assertThat(parsed.get(0).effectiveTime()).isEqualTo(Instant.parse("2026-12-07T06:30:00Z"));
        assertThat(parsed.get(1).delayMinutes()).isEqualTo(7);
    }

    @Nested
    class RecordedLauffen {

        final List<Departure> all = departures("efa-bw-dm-lauffen-bahnhof-2026-12-06.json");

        @Test
        void parsesAllTwentyFiveDepartures() {
            assertThat(all).hasSize(25);
            assertThat(all).allSatisfy(d -> assertThat(d.plannedTime()).isNotNull());
        }

        @Test
        void firstDepartureIsDelayedMex12ToHeilbronnOnPlatform2() {
            Departure d = all.getFirst();
            assertThat(d.lineNumber()).isEqualTo("MEX12");
            assertThat(d.lineName()).isEqualTo("R-Bahn MEX12");
            assertThat(d.label()).isEqualTo("MEX12");
            assertThat(d.product()).isEqualTo(ProductClass.REGIONAL_TRAIN);
            assertThat(d.productName()).isEqualTo("R-Bahn");
            assertThat(d.destination()).isEqualTo("Heilbronn Hauptbahnhof");
            assertThat(d.destinationId()).isEqualTo("5400026");
            assertThat(d.operator()).isEqualTo("DB Regio Stuttgart GmbH");
            assertThat(d.plannedTime()).isEqualTo(Instant.parse("2026-12-06T12:51:00Z"));
            assertThat(d.estimatedTime()).isEqualTo(Instant.parse("2026-12-06T12:59:00Z"));
            assertThat(d.delayMinutes()).isEqualTo(8);
            assertThat(d.realtime()).isTrue();
            assertThat(d.cancelled()).isFalse();
            assertThat(d.platform()).isEqualTo("2");
            assertThat(d.plannedPlatform()).isEqualTo("2");
            assertThat(d.platformChanged()).isFalse();
            assertThat(d.stopPointId()).isEqualTo("de:08125:1438:3:2");
            assertThat(d.tripId()).isEqualTo("19230-SBSMEX-8000141-120500");
            // 13:51 local in Berlin (UTC+1 in December)
            assertThat(d.plannedTime().atZone(BERLIN).toLocalTime()).hasToString("13:51");
        }

        @Test
        void remarksAreClassifiedAndFreeOfHtml() {
            List<Remark> remarks = all.getFirst().remarks();
            assertThat(remarks).extracting(Remark::kind)
                    .containsExactly(Remark.Kind.DISRUPTION, Remark.Kind.ATTRIBUTE, Remark.Kind.REALTIME);
            Remark disruption = remarks.getFirst();
            assertThat(disruption.title())
                    .isEqualTo("Heilbronn - Bietigheim: nächtliche Zugausfälle wegen Instandhaltungsmaßnahmen");
            assertThat(disruption.text()).startsWith("Wegen Instandhaltungsmaßnahmen").doesNotContain("<", ">");
            assertThat(remarks.get(1).title()).isEqualTo("WLAN verfügbar");
            assertThat(remarks.get(2).title()).isEqualTo("Verspätung aus vorheriger Fahrt");
        }

        @Test
        void departureWithoutEstimateHasNoRealtimeAndNoDelay() {
            Departure d = all.get(5); // MEX12 to Tübingen 14:07Z, no departureTimeEstimated
            assertThat(d.destination()).isEqualTo("Tübingen Hauptbahnhof");
            assertThat(d.estimatedTime()).isNull();
            assertThat(d.delayMinutes()).isNull();
            assertThat(d.realtime()).isFalse();
            assertThat(d.effectiveTime()).isEqualTo(d.plannedTime());
            assertThat(d.platform()).isEqualTo("3");
        }

        @Test
        void bus664FromStopPointHp2() {
            List<Departure> buses = all.stream().filter(d -> "664".equals(d.lineNumber())).toList();
            assertThat(buses).hasSize(2);
            Departure bus = buses.getFirst();
            assertThat(bus.product()).isEqualTo(ProductClass.BUS);
            assertThat(bus.productName()).isEqualTo("Bus");
            assertThat(bus.platform()).isEqualTo("Hp2");
            assertThat(bus.stopPointId()).isEqualTo("de:08125:1438:2:Hp2");
            assertThat(bus.destination()).isEqualTo("Brackenheim ZOB");
            assertThat(bus.operator()).isEqualTo("Omnibus-Verkehr Ruoff GmbH");
            assertThat(bus.delayMinutes()).isZero();
            assertThat(bus.realtime()).isTrue();
            assertThat(bus.remarks()).isEmpty();
        }

        @Test
        void mex18ToOsterburkenLeavesFromPlatform2() {
            assertThat(all).filteredOn(d -> "MEX18".equals(d.lineNumber())
                            && d.destination().startsWith("Osterburken"))
                    .isNotEmpty()
                    .allSatisfy(d -> assertThat(d.platform()).isEqualTo("2"));
        }
    }

    @Nested
    class RecordedMondayMorning {

        @Test
        void itdTimeIsLocalTime() {
            List<Departure> all = departures("efa-bw-dm-lauffen-bahnhof-mon-0630-recorded-2026-12-06.json");
            assertThat(all).hasSize(30);
            ZonedDateTime first = all.getFirst().plannedTime().atZone(BERLIN);
            assertThat(first.toLocalDate()).hasToString("2026-12-07");
            assertThat(first.toLocalTime()).hasToString("06:30");
            assertThat(all).anySatisfy(d -> {
                assertThat(d.lineNumber()).isEqualTo("RE 8");
                assertThat(d.destination()).isEqualTo("Stuttgart Hauptbahnhof");
            });
            assertThat(all).filteredOn(d -> d.product() == ProductClass.BUS)
                    .extracting(Departure::platform).containsOnly("Hp1", "Hp2");
            assertThat(all).allSatisfy(d -> assertThat(d.estimatedTime()).isNull());
        }
    }

    @Nested
    class RecordedVvs {

        final List<Departure> all = departures("vvs-dm-lauffen-bahnhof-2026-12-06.json");

        @Test
        void productClassZeroIsRegionalTrainAndGleisPrefixIsStripped() {
            Departure first = all.getFirst();
            assertThat(first.lineNumber()).isEqualTo("MEX12");
            assertThat(first.product()).isEqualTo(ProductClass.REGIONAL_TRAIN);
            assertThat(first.platform()).isEqualTo("2");
            assertThat(first.plannedPlatform()).isEqualTo("2");
            assertThat(first.platformChanged()).isFalse();
        }

        @Test
        void routeIsKeptButViaOnlyWhenTheCurrentStopIsInTheRoute() {
            Departure north = all.getFirst(); // "Tübingen - Stuttgart - Heilbronn", Lauffen not listed
            assertThat(north.route()).isEqualTo("Tübingen - Stuttgart - Heilbronn");
            assertThat(north.via()).as("stops ahead unknown: Heilbronn is in both directions' route").isEmpty();
            Departure bus = all.stream().filter(d -> "664".equals(d.lineNumber())).findFirst().orElseThrow();
            assertThat(bus.route()).isEqualTo("Lauffen - Hausen - Meimsheim - Brackenheim");
            assertThat(bus.via()).as("between here and the destination (Brackenheim ZOB)")
                    .containsExactly("Hausen", "Meimsheim");
            DepartureFilter viaMeimsheim = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(),
                    Set.of("Meimsheim"));
            assertThat(all).filteredOn(viaMeimsheim::matches).extracting(Departure::lineNumber).containsOnly("664");
        }

        @Test
        void viaStaysEmptyWhenTheRouteTextIsAmbiguousOrRunsAgainstTheTrip() {
            JsonObject here = JsonValues.parseObject("{\"name\":\"Lauffen (Neckar) Bahnhof\"}");
            JsonObject brackenheim = JsonValues.parseObject("{\"name\":\"Brackenheim ZOB\"}");
            JsonObject heilbronn = JsonValues.parseObject("{\"name\":\"Heilbronn Hauptbahnhof\"}");
            assertThat(EfaResponseParser.viaAhead("Lauffen - Hausen - Brackenheim", here, brackenheim))
                    .containsExactly("Hausen");
            assertThat(EfaResponseParser.viaAhead("Brackenheim - Hausen - Lauffen", here, brackenheim))
                    .as("destination before the current stop").isEmpty();
            assertThat(EfaResponseParser.viaAhead("Lauffen - Hausen - Brackenheim", here, heilbronn))
                    .as("destination not in the text").isEmpty();
            assertThat(EfaResponseParser.viaAhead("Lauffen - Hausen - Lauffen - Brackenheim", here, brackenheim))
                    .as("current stop twice").isEmpty();
            assertThat(EfaResponseParser.viaAhead(
                    "Heilbronn - Flein - Neckarwestheim (- Lauffen(N)) - Brackenheim", here, brackenheim))
                    .as("optional part in parentheses").isEmpty();
            assertThat(EfaResponseParser.viaAhead(null, here, brackenheim)).isEmpty();
        }

        @Test
        void busPlatformComesFromPlatformProperty() {
            Departure bus = all.stream().filter(d -> "664".equals(d.lineNumber())).findFirst().orElseThrow();
            assertThat(bus.product()).isEqualTo(ProductClass.BUS);
            assertThat(bus.platform()).isEqualTo("Hp2");
        }
    }

    @Nested
    class DerivedVariants {

        @Test
        void delay() {
            Departure d = departures("efa-bw-dm-variant-delay.json").get(2);
            assertThat(d.lineNumber()).isEqualTo("MEX18");
            assertThat(d.delayMinutes()).isEqualTo(25);
            assertThat(d.effectiveTime()).isEqualTo(Instant.parse("2026-12-06T13:41:00Z"));
        }

        @Test
        void cancellationByFlagAndByRealtimeStatus() {
            List<Departure> all = departures("efa-bw-dm-variant-cancelled.json");
            assertThat(all.get(1).cancelled()).as("isCancelled=true").isTrue();
            assertThat(all.get(3).cancelled()).as("realtimeStatus TRIP_CANCELLED").isTrue();
            assertThat(all).filteredOn(Departure::cancelled).hasSize(2);
        }

        @Test
        void platformChange() {
            Departure d = departures("efa-bw-dm-variant-platform-change.json").getFirst();
            assertThat(d.platform()).isEqualTo("3");
            assertThat(d.plannedPlatform()).isEqualTo("2");
            assertThat(d.platformChanged()).isTrue();
            assertThat(d.displayPlatform()).isEqualTo("3");
        }

        @Test
        void bus() {
            List<Departure> all = departures("efa-bw-dm-variant-bus.json");
            assertThat(all).hasSize(2).allSatisfy(d -> {
                assertThat(d.product()).isEqualTo(ProductClass.BUS);
                assertThat(d.platform()).isEqualTo("Hp2");
            });
            assertThat(all.getFirst().delayMinutes()).isEqualTo(4);
        }

        @Test
        void errorResponseIsAProviderError() {
            assertThatThrownBy(() -> departures("efa-bw-dm-variant-error.json"))
                    .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                        assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.PROVIDER_ERROR);
                        assertThat(e.getMessage()).contains("-8011");
                    });
        }

        @Test
        void emptyStopEventsGiveAnEmptyList() {
            assertThat(departures("efa-bw-dm-variant-empty.json")).isEmpty();
        }

        @Test
        void missingFieldsAreTolerated() {
            List<Departure> all = departures("efa-bw-dm-variant-sparse.json");
            assertThat(all).as("the event without any time is skipped").hasSize(9);
            Departure noProduct = all.getFirst();
            assertThat(noProduct.product()).isEqualTo(ProductClass.OTHER);
            assertThat(noProduct.operator()).isNull();
            assertThat(noProduct.destination()).isNull();
            assertThat(noProduct.platform()).as("from location.disassembledName").isEqualTo("2");
            assertThat(all.get(1).plannedTime()).as("from departureTimeBaseTimetable")
                    .isEqualTo(Instant.parse("2026-12-06T13:07:00Z"));
            Departure noTransport = all.get(2); // original index 3
            assertThat(noTransport.label()).isEqualTo("?");
            assertThat(noTransport.lineNumber()).isNull();
            Departure noStatus = all.get(3); // original index 4
            assertThat(noStatus.realtime()).as("estimated time present").isTrue();
            assertThat(all.get(4).plannedTime()).as("+01:00 offset")
                    .isEqualTo(Instant.parse("2026-12-06T14:07:00Z"));
        }
    }

    @Test
    void recordedUnknownStopIsUnknownStop() {
        assertThatThrownBy(() -> departures("efa-bw-dm-unknown-stop-2026-12-06.json"))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.UNKNOWN_STOP));
    }

    @Test
    void htmlInsteadOfJsonIsAParseError() {
        assertThatThrownBy(() -> JsonValues.parseObject("<html><body>Wartung</body></html>"))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.PARSE));
        assertThatThrownBy(() -> JsonValues.parseObject("[]"))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.PARSE));
        assertThatThrownBy(() -> JsonValues.parseObject(""))
                .isInstanceOf(TransitProviderException.class);
    }

    @Nested
    class StopFinder {

        final List<Stop> stops = EfaResponseParser.parseStops(
                JsonValues.parseObject(fixture("efa/efa-bw-stopfinder-lauffen-2026-12-06.json")));

        @Test
        void returnsOnlyStopsBestMatchFirstDespiteTheErrorMessage() {
            // the recording also has a POI, a suburb and a systemMessages error -8011 next to the data
            assertThat(stops).hasSize(46);
            assertThat(stops).extracting(Stop::id).doesNotContain("suburbID:8125056:1:Lauffen (Neckar):1018858:5712709:MRCV");
            Stop first = stops.getFirst();
            assertThat(first.id()).isEqualTo("de:08125:1438");
            assertThat(first.name()).isEqualTo("Lauffen (Neckar), Bahnhof");
            assertThat(first.place()).isEqualTo("Lauffen (Neckar)");
            assertThat(first.coordinates()).isEqualTo(new GeoPoint(49.075924, 9.145487));
            assertThat(first.products()).containsExactlyInAnyOrder(
                    ProductClass.S_BAHN, ProductClass.BUS, ProductClass.REGIONAL_TRAIN);
            assertThat(stops.get(1).id()).isEqualTo("de:08125:1535");
        }

        @Test
        void errorWithoutLocationsIsAProviderError() {
            String json = """
                    {"systemMessages":[{"type":"error","module":"BROKER","code":-8011,"text":""}],"locations":[]}""";
            assertThatThrownBy(() -> EfaResponseParser.parseStops(JsonValues.parseObject(json)))
                    .isInstanceOfSatisfying(TransitProviderException.class,
                            e -> assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.PROVIDER_ERROR));
        }

        @Test
        void noLocationsAndNoErrorIsAnEmptyResult() {
            assertThat(EfaResponseParser.parseStops(JsonValues.parseObject("{\"systemMessages\":[]}"))).isEmpty();
        }

        @Test
        void nonWgs84CoordinatesAreIgnored() {
            String json = """
                    {"locations":[{"id":"de:1:2","type":"stop","name":"X","coord":[5712246.0,1018071.0]}]}""";
            assertThat(EfaResponseParser.parseStops(JsonValues.parseObject(json)).getFirst().coordinates()).isNull();
        }
    }
}
