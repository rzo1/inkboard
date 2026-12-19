package dev.inkboard.transit.provider.openboards;

import dev.inkboard.transit.TestSupport.FakeHttp;
import dev.inkboard.transit.http.HttpRequestData;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.ProductClass;
import dev.inkboard.transit.model.Remark;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import jakarta.json.JsonObject;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static dev.inkboard.transit.TestSupport.BERLIN;
import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Against fixtures written from the OpenAPI documentation; not verified against the live API. */
class OpenBoardsProviderTest {

    static final Instant NOW = Instant.parse("2026-12-06T12:47:31.250Z");
    final String board = fixture("openboards/openboards-departures-lauffen-from-schema.json");

    List<Departure> parse() {
        return OpenBoardsParser.parseDepartures(JsonValues.parseObject(board), BERLIN);
    }

    @Test
    void parsesDelayPlatformDestinationOperatorAndMessages() {
        List<Departure> all = parse();
        assertThat(all).as("the entry without times is skipped").hasSize(4);

        Departure mex12 = all.getFirst();
        assertThat(mex12.lineNumber()).isEqualTo("MEX12");
        assertThat(mex12.lineName()).isEqualTo("MEX 12 (19230)");
        assertThat(mex12.productName()).isEqualTo("MEX");
        assertThat(mex12.product()).isEqualTo(ProductClass.REGIONAL_TRAIN);
        assertThat(mex12.plannedTime()).isEqualTo(Instant.parse("2026-12-06T12:51:00Z"));
        assertThat(mex12.estimatedTime()).isEqualTo(Instant.parse("2026-12-06T12:59:00Z"));
        assertThat(mex12.delayMinutes()).isEqualTo(8);
        assertThat(mex12.realtime()).isTrue();
        assertThat(mex12.platform()).isEqualTo("2");
        assertThat(mex12.destination()).isEqualTo("Heilbronn Hbf");
        assertThat(mex12.destinationId()).isEqualTo("8099902");
        assertThat(mex12.operator()).isEqualTo("DB Regio Baden-Württemberg");
        assertThat(mex12.tripId()).isEqualTo("placeholder-journey-1");
        assertThat(mex12.stopPointId()).isEqualTo("8099901");
        assertThat(mex12.remarks()).extracting(Remark::kind, Remark::title).containsExactly(
                org.assertj.core.groups.Tuple.tuple(Remark.Kind.REALTIME, "Verspätung eines vorausfahrenden Zuges"),
                org.assertj.core.groups.Tuple.tuple(Remark.Kind.ATTRIBUTE, "WLAN verfügbar"));
    }

    @Test
    void cancelledScheduleOnlyDepartureHasNoEstimate() {
        Departure d = parse().get(1);
        assertThat(d.cancelled()).isTrue();
        assertThat(d.realtime()).isFalse();
        assertThat(d.estimatedTime()).isNull();
        assertThat(d.destination()).isEqualTo("Tübingen Hbf");
        Remark note = d.remarks().getFirst();
        assertThat(note.kind()).isEqualTo(Remark.Kind.DISRUPTION);
        assertThat(note.title()).isEqualTo("Bauarbeiten Heilbronn – Bietigheim");
        assertThat(note.text()).isEqualTo("Wegen Bauarbeiten Zugausfälle zwischen Bietigheim und Heilbronn. "
                + "Es fahren Ersatzbusse.");
    }

    @Test
    void platformChangeAndDestinationFromStopPlaces() {
        Departure d = parse().get(2);
        assertThat(d.lineNumber()).isEqualTo("MEX18");
        assertThat(d.plannedPlatform()).isEqualTo("2");
        assertThat(d.platform()).isEqualTo("3");
        assertThat(d.platformChanged()).isTrue();
        assertThat(d.destination()).isEqualTo("Osterburken");
        assertThat(d.delayMinutes()).isEqualTo(2);
    }

    @Test
    void viaStopsAheadAreResolvedToNamesAndDriveTheViaFilter() {
        List<Departure> all = parse();
        assertThat(all.get(2).via()).containsExactly("Heilbronn Hbf");
        assertThat(all.get(1).via()).as("unknown EVA skipped").containsExactly("Stuttgart Hbf");
        assertThat(all.get(0).via()).isEmpty();
        DepartureFilter towardsHeilbronn = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of("Heilbronn"));
        assertThat(all).filteredOn(towardsHeilbronn::matches).extracting(Departure::lineNumber)
                .containsExactly("MEX12", "MEX18");
    }

    @Test
    void malformedKeyIsNotSentAndNotShown() {
        FakeHttp http = FakeHttp.ok(board);
        OpenBoardsProvider db = new OpenBoardsProvider(OpenBoardsConfig.of("db", "client", "KEY-42\r\nX-Evil: 1"),
                http);
        assertThatThrownBy(() -> db.departures("de:08125:1438", NOW, 5, null))
                .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.NOT_CONFIGURED);
                    assertThat(e.getMessage()).doesNotContain("KEY-42");
                });
        assertThat(http.requests).isEmpty();
    }

    @Test
    void replacementBus() {
        Departure d = parse().get(3);
        assertThat(d.product()).isEqualTo(ProductClass.BUS);
        assertThat(d.lineNumber()).isEqualTo("Bus 19999");
        assertThat(d.platform()).isEqualTo("A");
        assertThat(d.destination()).isEqualTo("Stuttgart Hbf");
    }

    @Test
    void missingDeparturesArrayIsAParseError() {
        assertThatThrownBy(() -> OpenBoardsParser.parseDepartures(JsonValues.parseObject("{\"meta\":{}}"), BERLIN))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(Kind.PARSE));
        assertThat(OpenBoardsParser.parseDepartures(JsonValues.parseObject("{\"departures\":[]}"), BERLIN)).isEmpty();
    }

    @Test
    void requestFollowsTheDocumentedShape() {
        FakeHttp http = FakeHttp.ok(board);
        OpenBoardsProvider db = new OpenBoardsProvider(OpenBoardsConfig.of("db", "client-1", "key-2"), http);

        List<Departure> result = db.departures("de:08125:1438", NOW, 2, DepartureFilter.NONE);

        assertThat(result).hasSize(2);
        HttpRequestData r = http.last();
        assertThat(r.method()).isEqualTo("POST");
        assertThat(r.uri()).hasToString(
                "https://apis.deutschebahn.com/db-api-marketplace/apis/open-boards/v1/departures");
        assertThat(r.headers())
                .containsEntry("DB-Client-ID", "client-1")
                .containsEntry("DB-Api-Key", "key-2")
                .containsEntry("Content-Type", "application/json")
                .containsEntry("Accept", OpenBoardsProvider.ACCEPT);
        JsonObject body = JsonValues.parseObject(new String(r.body(), StandardCharsets.UTF_8));
        assertThat(body.getJsonObject("stopPlaceOrStation").getJsonArray("dhids").getString(0))
                .isEqualTo("de:08125:1438");
        assertThat(body.getJsonObject("timeWindow").getString("timeStart")).isEqualTo("2026-12-06T12:47:31Z");
        assertThat(body.getJsonObject("timeWindow").getInt("entryCount")).isEqualTo(40);
        assertThat(body.getInt("maxEntriesPerTransportType")).isEqualTo(40);
        assertThat(body.getInt("maxViaStops")).isEqualTo(OpenBoardsProvider.MAX_VIA_STOPS);
        assertThat(r.toString()).doesNotContain("key-2").doesNotContain("client-1");
        assertThat(db.attribution()).isEqualTo(Attributions.DB_OPENBOARDS);
    }

    @Test
    void evaNumbersUseTheEvaField() {
        JsonObject body = JsonValues.parseObject(OpenBoardsProvider.requestBody("8000157", NOW, 10));
        assertThat(body.getJsonObject("stopPlaceOrStation").containsKey("evaNumbers")).isTrue();
        assertThat(body.getJsonObject("stopPlaceOrStation").containsKey("dhids")).isFalse();
    }

    @Test
    void withoutCredentialsNothingIsSent() {
        FakeHttp http = FakeHttp.ok(board);
        OpenBoardsProvider db = new OpenBoardsProvider(OpenBoardsConfig.of("db", null, " "), http);
        assertThatThrownBy(() -> db.departures("de:08125:1438", NOW, 5, null))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(Kind.NOT_CONFIGURED));
        assertThat(http.requests).isEmpty();
    }

    @Test
    void notFoundProblemBecomesUnknownStop() {
        FakeHttp http = FakeHttp.status(404, fixture("openboards/openboards-problem-404-from-schema.json"));
        OpenBoardsProvider db = new OpenBoardsProvider(OpenBoardsConfig.of("db", "c", "k"), http);
        assertThatThrownBy(() -> db.departures("de:00000:1", NOW, 5, null))
                .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.UNKNOWN_STOP);
                    assertThat(e.getMessage()).contains("No stop-place found");
                });
    }

    @Test
    void authAndRateLimitErrors() {
        assertThatThrownBy(() -> new OpenBoardsProvider(OpenBoardsConfig.of("db", "c", "k"),
                FakeHttp.status(401, "Unauthorized")).departures("de:1:2", NOW, 5, null))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(Kind.AUTH));
        assertThatThrownBy(() -> new OpenBoardsProvider(OpenBoardsConfig.of("db", "c", "k"),
                FakeHttp.status(429, "")).departures("de:1:2", NOW, 5, null))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(Kind.RATE_LIMITED));
    }

    @Test
    void noStopSearchOnlyIdEcho() {
        FakeHttp http = FakeHttp.ok(board);
        OpenBoardsProvider db = new OpenBoardsProvider(OpenBoardsConfig.of("db", "c", "k"), http);
        assertThat(db.supportsStopSearch()).isFalse();
        assertThat(db.searchStops("Lauffen")).isEmpty();
        assertThat(db.searchStops(" de:08125:1438 ")).singleElement()
                .satisfies(s -> assertThat(s.id()).isEqualTo("de:08125:1438"));
        assertThat(db.searchStops("8000157")).hasSize(1);
        assertThat(http.requests).isEmpty();
    }

    @Test
    void configMasksSecrets() {
        OpenBoardsConfig config = OpenBoardsConfig.of("db", "client-1", "key-2");
        assertThat(config.toString()).doesNotContain("client-1").doesNotContain("key-2");
        assertThat(config.hasCredentials()).isTrue();
    }

    @Test
    void typeMapping() {
        assertThat(OpenBoardsParser.mapType("HIGH_SPEED_TRAIN")).isEqualTo(ProductClass.LONG_DISTANCE_TRAIN);
        assertThat(OpenBoardsParser.mapType("CITY_TRAIN")).isEqualTo(ProductClass.S_BAHN);
        assertThat(OpenBoardsParser.mapType("SHUTTLE")).isEqualTo(ProductClass.BUS);
        assertThat(OpenBoardsParser.mapType("FLIGHT")).isEqualTo(ProductClass.OTHER);
        assertThat(OpenBoardsParser.mapType(null)).isEqualTo(ProductClass.OTHER);
        assertThat(Set.of(ProductClass.values())).contains(ProductClass.FERRY);
    }
}
