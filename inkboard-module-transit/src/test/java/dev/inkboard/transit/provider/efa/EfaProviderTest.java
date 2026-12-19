package dev.inkboard.transit.provider.efa;

import dev.inkboard.transit.TestSupport.FakeHttp;
import dev.inkboard.transit.http.HttpRequestData;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Departures;
import dev.inkboard.transit.model.ProductClass;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EfaProviderTest {

    static final String STOP = "de:08125:1438";
    static final Instant NOW = Instant.parse("2026-12-06T12:47:00Z");
    final String dm = fixture("efa/efa-bw-dm-lauffen-bahnhof-2026-12-06.json");

    @Test
    void departureMonitorRequestUsesTheVerifiedParametersAndLocalTime() {
        FakeHttp http = FakeHttp.ok(dm);
        EfaProvider efa = new EfaProvider(EfaConfig.efaBw("efa-bw"), http);

        efa.departures(STOP, Instant.parse("2026-12-07T05:30:00Z"), 10, DepartureFilter.NONE);

        HttpRequestData r = http.last();
        assertThat(r.method()).isEqualTo("GET");
        assertThat(r.uri()).hasToString("https://www.efa-bw.de/nvbw/XML_DM_REQUEST?outputFormat=rapidJSON"
                + "&type_dm=stop&name_dm=de:08125:1438&mode=direct&useRealtime=1&limit=40&SpEncId=0"
                + "&deleteAssignedStops_dm=1&useAllStops=1&coordOutputFormat=WGS84%5Bdd.ddddd%5D"
                + "&itdDate=20261207&itdTime=0630&itdDateTimeDepArr=dep");
        assertThat(r.headers()).containsEntry("Accept", "application/json").hasSize(1);
    }

    @Test
    void localTimeFollowsSummerTime() {
        FakeHttp http = FakeHttp.ok(dm);
        new EfaProvider(EfaConfig.efaBw("efa-bw"), http)
                .departures(STOP, Instant.parse("2027-03-29T04:30:00Z"), 10, DepartureFilter.NONE);
        assertThat(http.last().uri().getRawQuery()).contains("itdDate=20270329&itdTime=0630");
    }

    @Test
    void stopFinderRequestEncodesTheQuery() {
        FakeHttp http = FakeHttp.ok(fixture("efa/efa-bw-stopfinder-lauffen-2026-12-06.json"));
        EfaProvider efa = new EfaProvider(EfaConfig.efaBw("efa-bw"), http);

        assertThat(efa.searchStops("  Lauffen (Neckar) ")).hasSize(46);
        assertThat(http.last().uri()).hasToString("https://www.efa-bw.de/nvbw/XML_STOPFINDER_REQUEST"
                + "?outputFormat=rapidJSON&type_sf=any&name_sf=Lauffen%20%28Neckar%29&SpEncId=0"
                + "&coordOutputFormat=WGS84%5Bdd.ddddd%5D");
    }

    @Test
    void blankQueryMakesNoRequest() {
        FakeHttp http = FakeHttp.ok("{}");
        EfaProvider efa = new EfaProvider(EfaConfig.efaBw("efa-bw"), http);
        assertThat(efa.searchStops("  ")).isEmpty();
        assertThat(efa.searchStops(null)).isEmpty();
        assertThat(http.requests).isEmpty();
    }

    @Test
    void injectionInQueryStaysInsideTheParameter() {
        FakeHttp http = FakeHttp.ok("{\"locations\":[]}");
        new EfaProvider(EfaConfig.efaBw("efa-bw"), http).searchStops("a&name_dm=evil#x");
        assertThat(http.last().uri().getRawQuery()).contains("name_sf=a%26name_dm%3Devil%23x&");
        assertThat(http.last().uri().getRawFragment()).isNull();
    }

    @Test
    void apiKeyHeaderIsSentWhenConfigured() {
        FakeHttp http = FakeHttp.ok(dm);
        EfaConfig config = new EfaConfig("mobidata", URI.create("https://efa.example.org/json/"), "X-Api-Key",
                "secret-123", null, 25, null);
        new EfaProvider(config, http).departures(STOP, NOW, 5, DepartureFilter.NONE);

        assertThat(http.last().headers()).containsEntry("X-Api-Key", "secret-123");
        assertThat(http.last().uri().toString()).startsWith("https://efa.example.org/json/XML_DM_REQUEST?");
        assertThat(http.last().toString()).doesNotContain("secret-123");
        assertThat(config.toString()).doesNotContain("secret-123");
    }

    @Test
    void filtersSortsAndLimits() {
        EfaProvider efa = new EfaProvider(EfaConfig.efaBw("efa-bw"), FakeHttp.ok(dm));

        List<Departure> towardsHeilbronn = efa.departures(STOP, NOW, 3,
                new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("2")));
        assertThat(towardsHeilbronn).hasSize(3)
                .extracting(Departure::label).containsExactly("MEX12", "MEX18", "MEX12");
        assertThat(towardsHeilbronn).isSortedAccordingTo(Departures.BY_EFFECTIVE_TIME);

        List<Departure> buses = efa.departures(STOP, NOW, 10,
                new DepartureFilter(Set.of(), Set.of(ProductClass.BUS), Set.of(), Set.of(), Set.of()));
        assertThat(buses).hasSize(2).allSatisfy(d -> assertThat(d.lineNumber()).isEqualTo("664"));

        List<Departure> mex18 = efa.departures(STOP, NOW, 25,
                new DepartureFilter(Set.of("mex 18"), Set.of(), Set.of("tuebingen"), Set.of(), Set.of()));
        assertThat(mex18).isNotEmpty().allSatisfy(d -> {
            assertThat(d.lineNumber()).isEqualTo("MEX18");
            assertThat(d.destination()).isEqualTo("Tübingen Hauptbahnhof");
        });
    }

    @ParameterizedTest
    @CsvSource({"401,AUTH", "403,AUTH", "429,RATE_LIMITED", "500,HTTP_STATUS", "302,HTTP_STATUS"})
    void httpErrorsAreMapped(int status, Kind kind) {
        EfaProvider efa = new EfaProvider(EfaConfig.efaBw("efa-bw"), FakeHttp.status(status, "nope"));
        assertThatThrownBy(() -> efa.departures(STOP, NOW, 5, DepartureFilter.NONE))
                .isInstanceOfSatisfying(TransitProviderException.class, e -> assertThat(e.kind()).isEqualTo(kind));
    }

    @Test
    void invalidArgumentsAreRejected() {
        EfaProvider efa = new EfaProvider(EfaConfig.efaBw("efa-bw"), FakeHttp.ok(dm));
        assertThatThrownBy(() -> efa.departures(" ", NOW, 5, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> efa.departures(STOP, NOW, 0, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void configValidation() {
        assertThatThrownBy(() -> new EfaConfig("x", URI.create("ftp://efa.example.org"), null, null, null, 10, null))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(Kind.URL_REJECTED));
        assertThatThrownBy(() -> new EfaConfig("x", URI.create("https://user:pw@efa.example.org"), null, null, null,
                10, null)).isInstanceOf(TransitProviderException.class);
        assertThatThrownBy(() -> new EfaConfig("x", URI.create("https://efa.example.org?a=b"), null, null, null, 10,
                null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EfaConfig.efaBw("x").withApiKey(null, "key"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EfaConfig.efaBw("x").withApiKey("Bad Header:", "key"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EfaConfig("x", EfaConfig.EFA_BW_BASE_URL, null, null, null, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void attributionFollowsTheHost() {
        assertThat(new EfaProvider(EfaConfig.efaBw("a"), FakeHttp.ok("{}")).attribution())
                .isEqualTo(Attributions.EFA_BW);
        assertThat(new EfaProvider(EfaConfig.vvs("b"), FakeHttp.ok("{}")).attribution())
                .isEqualTo(Attributions.VVS);
        assertThat(Attributions.forEfaHost("efa.example.org").shortText()).contains("efa.example.org");
        assertThat(Attributions.EFA_BW.shortText()).contains("NVBW").contains("dl-de/by-2-0");
    }

    @Test
    void encodeKeepsColons() {
        assertThat(EfaProvider.encode("de:08125:1438")).isEqualTo("de:08125:1438");
        assertThat(EfaProvider.encode("a b+c")).isEqualTo("a%20b%2Bc");
    }
}
