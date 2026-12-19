package dev.inkboard.weather.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.schedule.PlacedWidget;
import dev.inkboard.spi.schedule.TargetLayouts;
import dev.inkboard.spi.settings.SettingsStore;
import dev.inkboard.weather.WeatherModule;
import dev.inkboard.weather.rest.WarningsResource;
import dev.inkboard.weather.service.WarningsConfig;
import dev.inkboard.weather.service.WarningsLookupService;
import dev.inkboard.weather.service.WarningsScheduler;
import dev.inkboard.weather.service.WarningsService;
import dev.inkboard.weather.service.WarningsSettings;
import dev.inkboard.weather.service.WeatherConfig;
import dev.inkboard.weather.service.WeatherHttp;
import dev.inkboard.weather.warnings.LocationKey;
import dev.inkboard.weather.warnings.WarningFixtures;
import dev.inkboard.weather.warnings.WarningsState;
import dev.inkboard.weather.widget.WarningsData;
import dev.inkboard.weather.widget.WeatherWarningsWidget;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.apache.openejb.jee.WebApp;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * The DWD warnings as an ApplicationComposer application: real CDI, TomEE's {@code ManagedScheduledExecutorService}
 * running the background scheduler, the module's real HTTP client (SSRF guard, deadline) against a local WFS stub
 * serving the fixtures, the REST resource and the widget bean. The core's side of the SPI (targets, layouts,
 * settings, files, status page, clock) are doubles; nothing here needs the database (the interval lives in the core
 * settings, the cache in the data directory).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class WarningsComponentTest {

    private static final String SOURCE = "weather.warnings.49.070_9.150";
    private static final LocationKey HERE = new LocationKey(49.07, 9.15);
    private static final Wfs WFS = Wfs.start();

    @Inject
    private WarningsScheduler scheduler;

    @Inject
    private WarningsService warnings;

    @Inject
    private WarningsLookupService lookup;

    @Inject
    private WarningsResource resource;

    @Inject
    private WeatherWarningsWidget widget;

    @Inject
    private WarningsConfig config;

    private Path dataDir;

    @Module
    @Classes(cdi = true, value = {
            WeatherModule.class, WeatherConfig.class, WeatherHttp.class, WarningsConfig.class, WarningsSettings.class,
            WarningsService.class, WarningsScheduler.class, WarningsLookupService.class, WarningsResource.class,
            WeatherWarningsWidget.class,
            TestDoubles.Targets.class, TestDoubles.Status.class, TestDoubles.Files_.class,
            TestDoubles.ClockProducer.class, TestDoubles.Starter.class, Layouts.class, Settings.class})
    public WebApp app() {
        return new WebApp().contextRoot("warnings");
    }

    @Configuration
    public Properties configuration() throws IOException {
        dataDir = Files.createTempDirectory(Files.createDirectories(Path.of("target", "component-test")), "warnings-")
                .toAbsolutePath();
        TestDoubles.reset(dataDir);
        TestDoubles.targetRows = null; // no core_target table here (no database at all)
        // the demo fixture's clock: Tuesday 8 December 2026, 13:20 in Berlin
        TestDoubles.advance(Duration.between(TestDoubles.now(), WarningFixtures.DEMO_FETCHED));
        Layouts.WIDGETS.clear();
        Settings.VALUES.clear();
        System.setProperty("inkboard.weather.scheduler.initial-delay-seconds", "0");
        System.setProperty("inkboard.weather.scheduler.tick-seconds", "1");
        System.setProperty(WarningsConfig.WFS_URL, WFS.base());
        return new Properties();
    }

    @Test
    @Order(1)
    void theStubIsUsedAndNothingIsFetchedWithoutTheWidget() throws Exception {
        assertThat(config.base()).isEqualTo(WFS.base());
        TestDoubles.targets(TestDoubles.target("t-flur", "Flur", 49.07, 9.15));
        long ticks = scheduler.ticks();
        await("two ticks", () -> scheduler.ticks() >= ticks + 2);
        assertThat(WFS.requests.get()).isZero();
        assertThat(TestDoubles.status(SOURCE)).isEmpty();
        JsonObject overview = json(resource.overview());
        assertThat(overview.getJsonArray("locations")).isEmpty();
        assertThat(overview.getJsonObject("settings").getInt("intervalMinutes")).isEqualTo(10);
        assertThat(overview.getJsonObject("settings").getInt("staleAfterMinutes")).isEqualTo(30);
    }

    @Test
    @Order(2)
    void aPlacedWidgetIsFetchedInTheBackgroundAndRecordedOnTheStatusPage() throws Exception {
        Layouts.WIDGETS.put("t-flur", List.of(WeatherWarningsWidget.ID));
        await("a successful fetch", () -> TestDoubles.status(SOURCE).map(e -> e.lastSuccess() != null).orElse(false));
        assertThat(WFS.requests.get()).isEqualTo(1);
        assertThat(WFS.lastQuery).contains("POINT(49.070 9.150)", "typeNames=dwd:Warnungen_Gemeinden");
        TestDoubles.Entry entry = TestDoubles.status(SOURCE).orElseThrow();
        assertThat(entry.label().get(Locale.GERMAN)).isEqualTo("Wetterwarnungen Flur");
        assertThat(entry.label().get(Locale.ENGLISH)).isEqualTo("Weather warnings Flur");
        assertThat(entry.lastSuccess()).isEqualTo(WarningFixtures.DEMO_FETCHED);

        WarningsData data = lookup.lookup(context(49.0701, 9.1499));
        assertThat(data.state().data()).contains(WarningFixtures.demoSet());
        assertThat(data.staleAfter()).isEqualTo(Duration.ofMinutes(30));
        assertThat(lookup.lookup(context(null, null)).hasLocation()).isFalse();
        assertThat(dataDir.resolve("weather").resolve("dwd-warnings-49.070_9.150.json")).isRegularFile();

        JsonObject location = json(resource.overview()).getJsonArray("locations").getJsonObject(0);
        assertThat(location.getString("id")).isEqualTo("49.070_9.150");
        assertThat(location.getString("sourceId")).isEqualTo(SOURCE);
        assertThat(location.getString("areaName")).isEqualTo("Lauffen am Neckar");
        assertThat(location.getString("fetchedAt")).isEqualTo(WarningFixtures.DEMO_FETCHED.toString());
        assertThat(location.isNull("lastError")).isTrue();
        assertThat(location.getJsonArray("targets").getJsonObject(0).getString("name")).isEqualTo("Flur");
        // clock 13:20: the fog warning (until 11:00) is over and not listed
        assertThat(location.getJsonArray("warnings")).hasSize(6);
        JsonObject first = location.getJsonArray("warnings").getJsonObject(0);
        assertThat(first.getInt("level")).isEqualTo(4);
        assertThat(first.getJsonObject("event").getString("de")).isEqualTo("Extrem ergiebiger Dauerregen");
        assertThat(first.getJsonObject("levelText").getString("en")).isEqualTo("Extreme weather warning");
        assertThat(first.getJsonObject("period").getString("de")).isEqualTo("Di 21:00 – Do 07:00");
        // clock 13:20 local: the extreme rain starts at 21:00, the gale-force gusts (level 2, after the
        // Vorabinformation that ranks as level 3) are in force
        assertThat(first.getBoolean("active")).isFalse();
        assertThat(location.getJsonArray("warnings").getJsonObject(3).getInt("level")).isEqualTo(2);
        assertThat(location.getJsonArray("warnings").getJsonObject(3).getBoolean("active")).isTrue();
    }

    @Test
    @Order(3)
    void notDueBeforeTheIntervalThenFetchedAgain() throws Exception {
        long ticks = scheduler.ticks();
        await("two more ticks", () -> scheduler.ticks() >= ticks + 2);
        assertThat(WFS.requests.get()).as("10 minutes are not over").isEqualTo(1);
        TestDoubles.advance(Duration.ofMinutes(10));
        await("the next fetch", () -> WFS.requests.get() == 2);
    }

    @Test
    @Order(4)
    void aFailureKeepsTheDataAndIsShownWithTheLastSuccess() throws Exception {
        WFS.failing.set(true);
        Response accepted = resource.refresh();
        assertThat(accepted.getStatus()).isEqualTo(202);
        await("a failure on the status page", () -> TestDoubles.status(SOURCE)
                .map(e -> e.lastFailure() != null).orElse(false));
        TestDoubles.Entry entry = TestDoubles.status(SOURCE).orElseThrow();
        assertThat(entry.lastError()).contains("503");
        assertThat(entry.lastSuccess()).isNotNull();
        WarningsState state = warnings.state(HERE);
        assertThat(state.data()).isPresent();
        assertThat(state.lastError()).contains("503");
        JsonObject location = json(resource.overview()).getJsonArray("locations").getJsonObject(0);
        assertThat(location.getString("lastError")).contains("503");
        assertThat(location.getJsonArray("warnings")).isNotEmpty();

        // the Kindle still gets an image: the widget bean renders the kept data
        BufferedImage image = new BufferedImage(536, 400, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, 536, 400);
            RenderContext ctx = context(49.07, 9.15);
            widget.render(g, new Rectangle(0, 0, 536, 400), widget.configSchema().resolve(Json.createObjectBuilder()
                    .build()), ctx);
            assertThat(ctx.dataReports()).singleElement().extracting(r -> r.sourceId()).isEqualTo("weather.warnings");
        } finally {
            g.dispose();
        }
        int dark = 0;
        for (byte b : ((java.awt.image.DataBufferByte) image.getRaster().getDataBuffer()).getData()) {
            dark += (b & 0xFF) < 128 ? 1 : 0;
        }
        assertThat(dark).isGreaterThan(1000);
        WFS.failing.set(false);
    }

    @Test
    @Order(5)
    void theIntervalIsSavedValidatedAndUsed() throws Exception {
        JsonObject saved = json(resource.saveSettings(body("{\"intervalMinutes\":15}")));
        assertThat(saved.getInt("intervalMinutes")).isEqualTo(15);
        assertThat(saved.getInt("staleAfterMinutes")).isEqualTo(45);
        assertThat(Settings.VALUES).containsEntry("weather.warnings.intervalMinutes", "15");
        assertThat(lookup.lookup(context(49.07, 9.15)).staleAfter()).isEqualTo(Duration.ofMinutes(45));
        assertError(() -> resource.saveSettings(body("{\"intervalMinutes\":5}")), 400, "validation_failed");
        assertError(() -> resource.saveSettings(body("{\"intervalMinutes\":61}")), 400, "validation_failed");
        assertError(() -> resource.saveSettings(body("{\"intervalMinutes\":12.5}")), 400, "validation_failed");
        assertError(() -> resource.saveSettings(body("{\"intervalMinutes\":\"15\"}")), 400, "validation_failed");
        assertError(() -> resource.saveSettings(body("{}")), 400, "validation_failed");
        assertError(() -> resource.saveSettings(body("{")), 400, "invalid_json");
        assertThat(json(resource.saveSettings(body("{\"intervalMinutes\":10.0}"))).getInt("intervalMinutes"))
                .isEqualTo(10);
    }

    @Test
    @Order(6)
    void targetsAtTheSamePlaceShareOneFetchAndTargetsWithoutLocationAreListed() throws Exception {
        TestDoubles.targets(TestDoubles.target("t-flur", "Flur", 49.07, 9.15),
                TestDoubles.target("t-kueche", "Küche", 49.0702, 9.1498),
                TestDoubles.target("t-ohne", "Ohne Ort", null, null));
        Layouts.WIDGETS.put("t-kueche", List.of("weather.current", WeatherWarningsWidget.ID));
        Layouts.WIDGETS.put("t-ohne", List.of(WeatherWarningsWidget.ID));
        int before = WFS.requests.get();
        resource.refresh();
        await("the label with both targets", () -> TestDoubles.status(SOURCE)
                .map(e -> e.label().get(Locale.GERMAN).equals("Wetterwarnungen Flur, Küche")).orElse(false));
        assertThat(WFS.requests.get()).isEqualTo(before + 1);
        JsonObject overview = json(resource.overview());
        assertThat(overview.getJsonArray("locations")).hasSize(1);
        assertThat(overview.getJsonArray("locations").getJsonObject(0).getJsonArray("targets")).hasSize(2);
        assertThat(overview.getJsonArray("targetsWithoutLocation").getJsonObject(0).getString("targetId"))
                .isEqualTo("t-ohne");
    }

    @Test
    @Order(7)
    void aLocationNoLongerInUseLeavesTheStatusPage() throws Exception {
        Layouts.WIDGETS.clear();
        await("the status entry removed", () -> TestDoubles.status(SOURCE).isEmpty());
        assertThat(json(resource.overview()).getJsonArray("locations")).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private static RenderContext context(Double lat, Double lon) {
        RenderTarget target = new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), lat, lon);
        return RenderContext.builder(target).targetId("t-flur")
                .clock(Clock.fixed(TestDoubles.now(), ZoneOffset.UTC)).build();
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Timed out waiting for " + what);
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

    /** The core's layouts as far as the scheduler needs them: target id to widget type ids. */
    @ApplicationScoped
    public static class Layouts implements TargetLayouts {
        static final Map<String, List<String>> WIDGETS = new ConcurrentHashMap<>();

        @Override
        public List<TargetWidgets> targets() {
            List<TargetWidgets> all = new CopyOnWriteArrayList<>();
            WIDGETS.forEach((id, types) -> all.add(new TargetWidgets(id, ZoneId.of("Europe/Berlin"),
                    types.stream().map(type -> new PlacedWidget(type, JsonObject.EMPTY_JSON_OBJECT)).toList())));
            return all;
        }
    }

    /** The core's settings table in memory. */
    @ApplicationScoped
    public static class Settings implements SettingsStore {
        static final Map<String, String> VALUES = new ConcurrentHashMap<>();

        @Override
        public Optional<String> get(String key) {
            return Optional.ofNullable(VALUES.get(key));
        }

        @Override
        public void put(String key, String value) {
            if (value == null) {
                VALUES.remove(key);
            } else {
                VALUES.put(key, value);
            }
        }

        @Override
        public void remove(String key) {
            VALUES.remove(key);
        }

        @Override
        public Map<String, String> withPrefix(String prefix) {
            Map<String, String> result = new TreeMap<>();
            VALUES.forEach((k, v) -> {
                if (k.startsWith(prefix)) {
                    result.put(k, v);
                }
            });
            return result;
        }

        @Override
        public void putSecret(String key, String plaintext) {
            put(key, plaintext);
        }

        @Override
        public Optional<String> getSecret(String key) {
            return get(key);
        }
    }

    /** A local stand-in for DWD's GeoServer: the demo fixture for every point, or HTTP 503. */
    static final class Wfs {
        final AtomicInteger requests = new AtomicInteger();
        final AtomicBoolean failing = new AtomicBoolean();
        volatile String lastQuery;
        private final HttpServer server;

        private Wfs(HttpServer server) {
            this.server = server;
        }

        static Wfs start() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
                Wfs wfs = new Wfs(server);
                server.createContext("/geoserver/dwd/ows", wfs::handle);
                server.start();
                return wfs;
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        String base() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/geoserver/dwd/ows";
        }

        private void handle(HttpExchange exchange) throws IOException {
            requests.incrementAndGet();
            lastQuery = exchange.getRequestURI().getQuery();
            if (failing.get()) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            byte[] body = WarningFixtures.bytes(WarningFixtures.DEMO);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }
}
