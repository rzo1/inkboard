package dev.inkboard.weather.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.render.DataReport;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.rest.WeatherResource;
import dev.inkboard.weather.service.ForecastService;
import dev.inkboard.weather.service.StationAssignments;
import dev.inkboard.weather.service.StationService;
import dev.inkboard.weather.service.WeatherScheduler;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.widget.CurrentWeatherWidget;
import dev.inkboard.weather.widget.HourlyWeatherWidget;
import dev.inkboard.weather.widget.WeatherData;
import dev.inkboard.weather.widget.WeatherLookup;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * The weather module wired by the container: background refresh through the scheduler, station assignment
 * (nearest and override, persisted with JPA), REST, status page, widgets rendering from the cache, offline
 * behaviour, and that rendering never waits for a running fetch. The scheduler's own timer is effectively off
 * here (first tick after an hour), the tests run the ticks themselves; {@link WeatherSchedulerTimerTest} checks
 * the timer.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WeatherComponentTest extends WeatherComponentBase {

    private static final String LAUFFEN = "00000000-0000-4000-8000-00000000000a";
    private static final String KITCHEN = "00000000-0000-4000-8000-00000000000b";
    private static final String NOWHERE = "00000000-0000-4000-8000-00000000000c";

    @Inject
    private WeatherScheduler scheduler;

    @Inject
    private StationService stations;

    @Inject
    private StationAssignments assignments;

    @Inject
    private ForecastService forecasts;

    @Inject
    private WeatherResource resource;

    @Inject
    private WeatherLookup lookup;

    @Inject
    private CurrentWeatherWidget current;

    @Inject
    private HourlyWeatherWidget hourly;

    @Override
    protected int[] schedulerSeconds() {
        return new int[] {3600, 3600};
    }

    @Test
    @Order(1)
    void beforeTheFirstTickWidgetsExplainWhatIsMissing() {
        TestDoubles.targets(TestDoubles.target(LAUFFEN, "Lauffen", 49.07, 9.15),
                TestDoubles.target(NOWHERE, "Ohne Ort", null, null));

        assertThat(lookup.lookup(context(LAUFFEN, 49.07, 9.15)).problem()).isEqualTo(WeatherData.Problem.CATALOG_MISSING);
        assertThat(lookup.lookup(context(NOWHERE, null, null)).problem()).isEqualTo(WeatherData.Problem.NO_LOCATION);
        RenderContext ctx = context(LAUFFEN, 49.07, 9.15);
        render(current, ctx);
        assertThat(ctx.dataReports()).isEmpty();
        assertThat(STUB.catalogRequests()).as("rendering never fetches").isZero();
        assertThat(STUB.kmzRequests()).isZero();
    }

    @Test
    @Order(2)
    void aTickLoadsTheCatalogAndTheForecastOfEveryUsedStation() {
        scheduler.tick(false);

        assertThat(STUB.catalogRequests()).isEqualTo(1);
        assertThat(STUB.kmzRequests()).isEqualTo(1);
        assertThat(stations.catalog()).isPresent();
        Station q246 = stations.byId("Q246").orElseThrow();
        ForecastSnapshot snapshot = forecasts.snapshot(q246);
        assertThat(snapshot.status()).isEqualTo(ForecastSnapshot.Status.FRESH);
        assertThat(snapshot.forecast().orElseThrow().fetchedAt()).isEqualTo(TestDoubles.START);
        assertThat(dataDir.resolve("weather/mosmix_stationskatalog.cfg")).isRegularFile();
        assertThat(dataDir.resolve("weather/mosmix-forecast-Q246.tsv")).isRegularFile();

        TestDoubles.Entry station = TestDoubles.status("weather.station.Q246").orElseThrow();
        assertThat(station.lastSuccess()).isEqualTo(TestDoubles.START);
        assertThat(station.label().get(Locale.GERMAN)).isEqualTo("Wetter NECKARWESTHEIM KKW");
        assertThat(TestDoubles.status("weather.catalog").orElseThrow().lastSuccess()).isEqualTo(TestDoubles.START);

        // nothing due: no requests
        scheduler.tick(false);
        assertThat(STUB.kmzRequests()).isEqualTo(1);
        assertThat(STUB.catalogRequests()).isEqualTo(1);

        // an hour later: a conditional request, answered with 304
        TestDoubles.advance(Duration.ofMinutes(61));
        scheduler.tick(false);
        assertThat(STUB.kmzRequests()).isEqualTo(2);
        assertThat(STUB.notModified()).isEqualTo(1);
        assertThat(forecasts.snapshot(q246).forecast().orElseThrow().fetchedAt()).isEqualTo(TestDoubles.now());
    }

    @Test
    @Order(3)
    void widgetsRenderTheCachedForecastOfTheirTargetsStation() {
        RenderContext ctx = context(LAUFFEN, 49.07, 9.15);
        WeatherData data = lookup.lookup(ctx);
        assertThat(data.station().id()).isEqualTo("Q246");

        BufferedImage image = render(current, ctx);
        assertThat(ink(image)).isGreaterThan(0.02);
        assertThat(ctx.dataReports()).extracting(DataReport::sourceId).containsExactly("weather.mosmix");
        assertThat(ctx.dataReports().getFirst().dataTime()).isEqualTo(TestDoubles.now());
        assertThat(ctx.staleData()).isEmpty();
    }

    @Test
    @Order(4)
    void theOverviewShowsStationsSourcesAndFetchState() {
        JsonObject overview = json(resource.overview());

        assertThat(overview.getJsonObject("catalog").getBoolean("available")).isTrue();
        assertThat(overview.getJsonObject("catalog").getInt("stations")).isGreaterThan(1000);
        JsonObject lauffen = overview.getJsonArray("targets").getJsonObject(0);
        assertThat(lauffen.getString("targetId")).isEqualTo(LAUFFEN);
        assertThat(lauffen.getString("source")).isEqualTo("NEAREST");
        assertThat(lauffen.getJsonObject("station").getString("id")).isEqualTo("Q246");
        assertThat(lauffen.getJsonObject("station").getJsonNumber("distanceKm").doubleValue()).isBetween(3.0, 6.0);
        JsonObject nowhere = overview.getJsonArray("targets").getJsonObject(1);
        assertThat(nowhere.getString("problem")).isEqualTo("NO_LOCATION");
        assertThat(nowhere.isNull("station")).isTrue();

        JsonObject station = overview.getJsonArray("stations").getJsonObject(0);
        assertThat(station.getString("id")).isEqualTo("Q246");
        assertThat(station.getString("sourceId")).isEqualTo("weather.station.Q246");
        assertThat(station.getJsonArray("targets").getString(0)).isEqualTo(LAUFFEN);
        assertThat(station.getJsonObject("forecast").getString("status")).isEqualTo("FRESH");
        assertThat(station.getJsonObject("forecast").getString("issueTime")).isEqualTo("2026-12-06T09:00:00Z");
        assertThat(station.getJsonObject("forecast").isNull("lastError")).isTrue();
        assertThat(overview.getInt("refreshIntervalMinutes")).isEqualTo(60);
        assertThat(overview.getJsonObject("attribution").getString("de")).isEqualTo("Quelle: Deutscher Wetterdienst");
    }

    @Test
    @Order(5)
    void theStationPickerSearchesByNameAndListsNearbyStations() {
        JsonObject byName = json(resource.searchStations("Heilbronn", null, null, null));
        assertThat(byName.getBoolean("catalogAvailable")).isTrue();
        assertThat(byName.getJsonArray("stations").getJsonObject(0).getString("id")).isEqualTo("K2689");
        assertThat(byName.getJsonArray("stations").getJsonObject(0).containsKey("distanceKm")).isFalse();

        JsonObject umlaut = json(resource.searchStations("Köln", "49.07", "9.15", "5"));
        assertThat(umlaut.getJsonArray("stations")).isNotEmpty();
        assertThat(umlaut.getJsonArray("stations").getJsonObject(0).containsKey("distanceKm")).isTrue();

        JsonObject nearby = json(resource.searchStations("", "49.07", "9.15", "3"));
        assertThat(nearby.getJsonArray("stations")).hasSize(3);
        assertThat(nearby.getJsonArray("stations").getJsonObject(0).getString("id")).isEqualTo("Q246");

        JsonObject berlin = json(resource.searchStations(null, "52.52", "13.405", "1"));
        assertThat(berlin.getJsonArray("stations").getJsonObject(0).getString("id")).isEqualTo("10389");

        assertError(() -> resource.searchStations("x", null, null, "0"), 400, "validation_failed");
        assertError(() -> resource.searchStations("x", null, null, "51"), 400, "validation_failed");
        assertError(() -> resource.searchStations("x", "95", "9", null), 400, "validation_failed");
        assertError(() -> resource.searchStations("x", "49", null, null), 400, "validation_failed");
        assertError(() -> resource.searchStations("x".repeat(101), null, null, null), 400, "validation_failed");
    }

    @Test
    @Order(6)
    void aManualStationIsStoredAndUsedUntilItIsRemoved() throws Exception {
        JsonObject set = json(resource.setStation(LAUFFEN, body("{\"stationId\":\" k2689 \"}")));
        assertThat(set.getString("source")).isEqualTo("OVERRIDE");
        assertThat(set.getJsonObject("station").getString("id")).isEqualTo("K2689");
        assertThat(overrideRow(LAUFFEN)).isEqualTo("K2689");
        assertThat(lookup.lookup(context(LAUFFEN, 49.07, 9.15)).station().id()).isEqualTo("K2689");

        // the same after the overrides are read again from the database (a restart)
        assignments.loadOverrides();
        assertThat(assignments.resolve(LAUFFEN, 49.07, 9.15).station().name()).isEqualTo("HEILBRONN");

        // a target without location works with an override
        resource.setStation(NOWHERE, body("{\"stationId\":\"Q246\"}"));
        assertThat(lookup.lookup(context(NOWHERE, null, null)).station().id()).isEqualTo("Q246");
        assertThat(assignments.resolve(NOWHERE, null, null).distanceKm()).isNull();

        assertError(() -> resource.setStation(LAUFFEN, body("{\"stationId\":\"ZZZZ9\"}")), 400, "unknown_station");
        assertError(() -> resource.setStation(LAUFFEN, body("{\"stationId\":\"../x\"}")), 400, "validation_failed");
        assertError(() -> resource.setStation(LAUFFEN, body("{\"stationId\":42}")), 400, "validation_failed");
        assertError(() -> resource.setStation(LAUFFEN, body("[1]")), 400, "invalid_json");
        assertError(() -> resource.setStation(LAUFFEN, body("{")), 400, "invalid_json");
        assertError(() -> resource.setStation(LAUFFEN, new byte[0]), 400, "invalid_json");
        assertError(() -> resource.setStation("unknown", body("{\"stationId\":\"Q246\"}")), 404, "not_found");
        assertError(() -> resource.clearStation("unknown"), 404, "not_found");

        JsonObject cleared = json(resource.clearStation(LAUFFEN));
        assertThat(cleared.getString("source")).isEqualTo("NEAREST");
        assertThat(cleared.getJsonObject("station").getString("id")).isEqualTo("Q246");
        assertThat(overrideRow(LAUFFEN)).isNull();
    }

    @Test
    @Order(7)
    void overridesOfDeletedTargetsAreRemovedByTheScheduler() throws Exception {
        TestDoubles.targets(TestDoubles.target(LAUFFEN, "Lauffen", 49.07, 9.15),
                TestDoubles.target(NOWHERE, "Ohne Ort", null, null), TestDoubles.target(KITCHEN, "Küche", 52.52, 13.405));
        resource.setStation(KITCHEN, body("{\"stationId\":\"K2689\"}"));
        assertThat(overrideRow(KITCHEN)).isEqualTo("K2689");

        TestDoubles.targets(TestDoubles.target(LAUFFEN, "Lauffen", 49.07, 9.15),
                TestDoubles.target(NOWHERE, "Ohne Ort", null, null));
        scheduler.tick(false);

        assertThat(overrideRow(KITCHEN)).isNull();
        assertThat(assignments.overrides()).doesNotContainKey(KITCHEN).containsKey(NOWHERE);
        assertThat(TestDoubles.status("weather.station.K2689")).as("no longer used").isEmpty();
    }

    @Test
    @Order(8)
    void whenDwdIsUnreachableTheOldForecastIsShownAndTheFooterMarksIt() {
        Station q246 = stations.byId("Q246").orElseThrow();
        var fetchedAt = forecasts.snapshot(q246).forecast().orElseThrow().fetchedAt();
        STUB.mode(DwdStub.Mode.ERROR);
        try {
            TestDoubles.advance(Duration.ofMinutes(61));
            scheduler.tick(false);

            ForecastSnapshot snapshot = forecasts.snapshot(q246);
            assertThat(snapshot.status()).isEqualTo(ForecastSnapshot.Status.STALE);
            assertThat(snapshot.lastError()).contains("503");
            TestDoubles.Entry status = TestDoubles.status("weather.station.Q246").orElseThrow();
            assertThat(status.lastFailure()).isEqualTo(TestDoubles.now());
            assertThat(status.lastError()).contains("503");
            assertThat(status.lastSuccess()).isEqualTo(fetchedAt);
            JsonObject overview = json(resource.overview());
            assertThat(overview.getJsonArray("stations").getJsonObject(0).getJsonObject("forecast")
                    .getString("lastError")).contains("503");

            // three hours without a successful fetch: the image still shows the forecast, the footer marks it
            TestDoubles.advance(Duration.ofHours(2));
            RenderContext ctx = context(LAUFFEN, 49.07, 9.15);
            BufferedImage image = render(hourly, ctx);
            assertThat(ink(image)).isGreaterThan(0.02);
            assertThat(ctx.staleData()).extracting(DataReport::sourceId).containsExactly("weather.mosmix");
            assertThat(ctx.staleData().getFirst().dataTime()).isEqualTo(fetchedAt);
        } finally {
            STUB.mode(DwdStub.Mode.OK);
        }
        // back online: the next due tick recovers (retry after 15 minutes)
        TestDoubles.advance(Duration.ofMinutes(16));
        scheduler.tick(false);
        assertThat(forecasts.snapshot(q246).status()).isEqualTo(ForecastSnapshot.Status.FRESH);
        assertThat(TestDoubles.status("weather.station.Q246").orElseThrow().lastSuccess()).isEqualTo(TestDoubles.now());
    }

    @Test
    @Order(9)
    void renderingNeverWaitsForARunningFetch() throws Exception {
        Station q246 = stations.byId("Q246").orElseThrow();
        STUB.mode(DwdStub.Mode.STALL_KMZ);
        TestDoubles.advance(Duration.ofMinutes(61));
        // the stub sends the headers and a few bytes of the KMZ, then stalls (also for conditional requests)
        CompletableFuture<Void> tick = CompletableFuture.runAsync(() -> scheduler.tick(true));
        try {
            assertThat(STUB.awaitStalled(10)).as("the fetch is stalled in the body").isTrue();
            // the stall is the latch: it is only released below, so renders that return now did not wait for the
            // fetch (no wall-clock bound, which could flake under load; the get() bound only guards a deadlock)
            CompletableFuture<Void> renders = CompletableFuture.runAsync(() -> {
                for (int i = 0; i < 5; i++) {
                    RenderContext ctx = context(LAUFFEN, 49.07, 9.15);
                    render(current, ctx);
                    assertThat(ctx.dataReports()).hasSize(1);
                }
            });
            renders.get(60, TimeUnit.SECONDS);
            assertThat(tick.isDone()).as("the fetch is still stalled after the five renders returned").isFalse();
            assertThat(forecasts.snapshot(q246).refreshing()).isTrue();
            JsonObject overview = json(resource.overview());
            assertThat(overview.getJsonArray("stations").getJsonObject(0).getJsonObject("forecast")
                    .getBoolean("refreshing")).isTrue();
        } finally {
            STUB.release();
            STUB.mode(DwdStub.Mode.OK);
        }
        tick.get(40, TimeUnit.SECONDS);
        // the flag must clear once the released fetch has ended; polled (bounded) instead of assuming that this
        // happens before tick() returns
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (forecasts.snapshot(q246).refreshing() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(forecasts.snapshot(q246).refreshing()).isFalse();
    }

    @Test
    @Order(10)
    void refreshNowRunsInTheBackgroundOnTheManagedExecutor() throws Exception {
        int before = STUB.kmzRequests();
        Response response = resource.refresh();
        assertThat(response.getStatus()).isEqualTo(202);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (STUB.kmzRequests() == before && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(STUB.kmzRequests()).isGreaterThan(before);
    }

    @Test
    @Order(11)
    void stationsNoLongerUsedLeaveTheStatusPage() {
        TestDoubles.targets(TestDoubles.target(NOWHERE, "Ohne Ort", null, null));
        resource.clearStation(NOWHERE);
        scheduler.tick(false);
        assertThat(TestDoubles.status("weather.station.Q246")).isEmpty();
        assertThat(TestDoubles.status("weather.catalog")).isPresent();
    }

    @Test
    @Order(12)
    void aStationInUseAgainWhoseFirstRefreshFailsKeepsItsCachedForecastAsLastSuccess() {
        // WeatherIT flake: override to another station and back, the entry was removed in between, then the
        // forced refresh failed and the status page showed the station as never fetched
        Station q246 = stations.byId("Q246").orElseThrow();
        var fetchedAt = forecasts.snapshot(q246).forecast().orElseThrow().fetchedAt();
        TestDoubles.targets(TestDoubles.target(LAUFFEN, "Flur", 49.07, 9.15));
        STUB.mode(DwdStub.Mode.ERROR);
        try {
            TestDoubles.advance(Duration.ofMinutes(1));
            scheduler.tick(true);
            TestDoubles.Entry status = TestDoubles.status("weather.station.Q246").orElseThrow();
            assertThat(status.lastError()).contains("503");
            assertThat(status.lastSuccess()).as("the cached forecast").isEqualTo(fetchedAt);
        } finally {
            STUB.mode(DwdStub.Mode.OK);
        }
    }

    // ---- helpers ----------------------------------------------------------------------------

    private static RenderContext context(String targetId, Double lat, Double lon) {
        RenderTarget target = new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), lat, lon);
        return RenderContext.builder(target).targetId(targetId)
                .clock(Clock.fixed(TestDoubles.now(), ZoneOffset.UTC)).build();
    }

    private static BufferedImage render(dev.inkboard.spi.WidgetType widget, RenderContext ctx) {
        BufferedImage image = new BufferedImage(536, 265, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(ctx.palette().white());
            g.fillRect(0, 0, 536, 265);
            TextPainter.applyHints(g);
            widget.render(g, new Rectangle(0, 0, 536, 265), widget.configSchema().defaults(), ctx);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static double ink(BufferedImage image) {
        int dark = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRaster().getSample(x, y, 0) < 250) {
                    dark++;
                }
            }
        }
        return dark / (double) (image.getWidth() * image.getHeight());
    }

    private static byte[] body(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static JsonObject json(Response response) {
        try (var reader = Json.createReader(new StringReader((String) response.getEntity()))) {
            return reader.readObject();
        }
    }

    private static void assertError(Runnable call, int status, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(WebApplicationException.class, e -> {
            assertThat(e.getResponse().getStatus()).isEqualTo(status);
            assertThat(json(e.getResponse()).getString("code")).isEqualTo(code);
        });
    }

    private String overrideRow(String targetId) throws SQLException {
        try (Connection c = database();
                var statement = c.prepareStatement("SELECT station_id FROM weather_station_override WHERE target_id = ?")) {
            statement.setString(1, targetId);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }
}
