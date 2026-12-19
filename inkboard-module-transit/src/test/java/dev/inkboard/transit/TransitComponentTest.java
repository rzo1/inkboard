package dev.inkboard.transit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.schedule.PlacedWidget;
import dev.inkboard.spi.schedule.RefreshWindow;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.testsupport.TestPostgres;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.commute.CommuteView;
import dev.inkboard.transit.config.CommuteInput;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.config.CommuteService;
import dev.inkboard.transit.config.ProviderConfig;
import dev.inkboard.transit.config.ProviderInput;
import dev.inkboard.transit.config.ProviderService;
import dev.inkboard.transit.config.TransitPersonHook;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.runtime.TransitHttp;
import dev.inkboard.transit.runtime.TransitRuntime;
import dev.inkboard.transit.schedule.TransitRefreshWindows;
import dev.inkboard.transit.testsupport.EfaStub;
import dev.inkboard.transit.testsupport.TransitDoubles;
import dev.inkboard.transit.web.TransitResource;
import dev.inkboard.transit.widget.DeparturesWidget;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.JaxbPersistenceFactory;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The transit module as an ApplicationComposer application: real CDI, JTA, the module's OpenJPA unit and Flyway
 * migrations on PostgreSQL (one database per test class), the real services, runtime (cache, prefetch, provider status), HTTP client with the
 * SSRF guard, widget and refresh windows, against a loopback EFA server answering with the Lauffen fixtures.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class TransitComponentTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** Monday 7 Dec 2026, 06:25 Berlin. */
    private static final Instant MONDAY_0625 = Instant.parse("2026-12-07T05:25:00Z");

    private final EfaStub stub;

    public TransitComponentTest() throws Exception {
        stub = new EfaStub();
    }

    @Module
    @Classes(cdi = true, value = {
            TransitModule.class, ProviderService.class, CommuteService.class, TransitPersonHook.class,
            TransitHttp.class, TransitRuntime.class, TransitRefreshWindows.class, DeparturesWidget.class,
            TransitDoubles.Infrastructure.class, TransitDoubles.TestClock.class, TransitDoubles.FakeCipher.class,
            TransitDoubles.RecordingStatus.class, TransitDoubles.Persons.class, TransitDoubles.Tx.class,
            TransitDoubles.Layouts.class, TransitResource.class})
    public WebApp app() {
        return new WebApp().contextRoot("transit");
    }

    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                TransitModule.class.getResource("/META-INF/persistence.xml"));
    }

    @Configuration
    public Properties configuration() {
        // one PostgreSQL database of the test container per test class (inkboard-testsupport)
        return TestPostgres.database(getClass()).openEjbProperties(16);
    }

    @Inject
    private TransitDoubles.Infrastructure infrastructure;
    @Inject
    private Jdbc jdbc;
    @Inject
    private TransitDoubles.TestClock clock;
    @Inject
    private TransitDoubles.RecordingStatus status;
    @Inject
    private TransitDoubles.Tx tx;
    @Inject
    private TransitDoubles.Layouts layouts;
    @Inject
    private ProviderService providers;
    @Inject
    private CommuteService commutes;
    @Inject
    private TransitPersonHook hook;
    @Inject
    private TransitRuntime runtime;
    @Inject
    private TransitRefreshWindows refreshWindows;
    @Inject
    private DeparturesWidget widget;
    @Inject
    private TransitResource resource;

    private String providerId;

    @BeforeEach
    void clean() throws InterruptedException {
        // a background refresh started by the previous case (shared runtime) must not land in this case's stub log
        assertThat(runtime.awaitIdle(Duration.ofSeconds(10))).isTrue();
        infrastructure.migrate();
        stub.reset();
        jdbc.update("DELETE FROM transit_commute");
        jdbc.update("DELETE FROM transit_provider WHERE id <> 'efa-bw'");
        jdbc.update("DELETE FROM core_person");
        jdbc.update("INSERT INTO core_person (id, name) VALUES (1, 'Anna'), (2, 'Ben')");
        clock.set(MONDAY_0625);
        ProviderConfig stubProvider = providers.create(ProviderInput.merge(null,
                json("{\"name\":\"Stub\",\"kind\":\"efa\",\"baseUrl\":\"" + stub.baseUrl() + "\"}")));
        providerId = stubProvider.id();
        runtime.providerChanged(providerId);
        layouts.set(List.of(TransitDoubles.Layouts.BERLIN_ALL));
        runtime.layoutsChanged();
    }

    @AfterAll
    void stopStub() {
        stub.close();
    }

    /** Sessions of this test database (other than the asking one) with an open transaction. */
    private long openTransactions() {
        return jdbc.queryOne("SELECT COUNT(*) FROM pg_stat_activity WHERE datname = current_database()"
                + " AND pid <> pg_backend_pid() AND xact_start IS NOT NULL", rs -> rs.getLong(1)).orElseThrow();
    }

    /**
     * No database transaction spans an HTTP exchange with a provider (the request pool has statement_timeout 8 s
     * and socketTimeout 10 s; a stalled provider must not hold a connection in a transaction): while the stub holds
     * the live preview's and the stop search's requests, no session of the database has an open transaction.
     */
    @Test
    void noDatabaseTransactionIsOpenWhileAProviderIsAsked() throws Exception {
        CommuteRecord commute = morningCommute();
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            stub.hold();
            Future<jakarta.ws.rs.core.Response> preview = callers.submit(
                    () -> resource.preview(Long.toString(commute.id())));
            assertThat(stub.awaitHeld(10)).isTrue();
            assertThat(openTransactions()).as("while the preview waits for the provider").isZero();

            Future<jakarta.ws.rs.core.Response> stops = callers.submit(() -> resource.stops(providerId, "Lauffen"));
            await(() -> stub.requests().stream().anyMatch(r -> r.contains("XML_STOPFINDER_REQUEST")));
            assertThat(openTransactions()).as("while the stop search waits for the provider").isZero();

            stub.release();
            assertThat(preview.get(20, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
            assertThat(stops.get(20, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
        } finally {
            stub.release();
            callers.shutdownNow();
        }
    }

    /** M9 final review: a stale edit form cannot overwrite a newer commute (lost update). */
    @Test
    void aStaleCommuteUpdateIsAConflictWithTheCurrentCommute() throws Exception {
        CommuteRecord created = morningCommute();
        CommuteRecord first = commutes.update(created.id(), created.version(),
                CommuteInput.merge(created, json("{\"walkingMinutes\":9}")));
        assertThat(first.version()).isGreaterThan(created.version());
        assertThatThrownBy(() -> commutes.update(created.id(), created.version(),
                CommuteInput.merge(created, json("{\"walkingMinutes\":3}"))))
                .isInstanceOfSatisfying(CommuteService.ConflictException.class,
                        e -> assertThat(e.current().walkingMinutes()).isEqualTo(9));

        String path = Long.toString(created.id());
        ApiError stale = org.assertj.core.api.Assertions.catchThrowableOfType(ApiError.class, () -> resource
                .updateCommute(path, null, ("{\"version\":" + created.version() + ",\"maxRows\":4}").getBytes()));
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("conflict");
        assertThat(stale.current().asJsonObject().getInt("walkingMinutes")).isEqualTo(9);
        assertThat(stale.current().asJsonObject().getInt("version")).isEqualTo(first.version());

        ApiError missing = org.assertj.core.api.Assertions.catchThrowableOfType(ApiError.class,
                () -> resource.updateCommute(path, null, "{\"maxRows\":4}".getBytes()));
        assertThat(missing.status()).isEqualTo(400);

        jakarta.ws.rs.core.Response ok = resource.updateCommute(path, null,
                ("{\"version\":" + first.version() + ",\"maxRows\":4}").getBytes());
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(commutes.commute(created.id()).maxRows()).isEqualTo(4);
    }

    /**
     * UI refresh, transit fix round 1: the detail page and the answer of a save compute "active" and the next window
     * in the household zone (?zone=, as the list does), not always in Europe/Berlin.
     */
    @Test
    void commuteDetailCreateAndUpdateUseTheGivenZone() {
        // Monday 05:25 UTC: 06:25 in Berlin (outside 05:00-06:00), 05:25 in London (inside)
        String body = "{\"name\":\"Early\",\"providerId\":\"" + providerId + "\",\"stopId\":\"de:08125:1438\","
                + "\"windows\":[{\"days\":[\"MON\"],\"start\":\"05:00\",\"end\":\"06:00\"}]}";
        JsonObject created = body(resource.createCommute("Europe/London", body.getBytes()));
        assertThat(created.getBoolean("active")).isTrue();
        String id = created.getString("id");

        assertThat(body(resource.getCommute(id, null)).getBoolean("active")).as("default zone Berlin").isFalse();
        JsonObject london = body(resource.getCommute(id, "Europe/London"));
        assertThat(london.getBoolean("active")).isTrue();
        assertThat(body(resource.getCommute(id, "Europe/Berlin")).getString("nextWindowStart"))
                .isEqualTo("2026-12-14T05:00+01:00");

        JsonObject updated = body(resource.updateCommute(id, "Europe/London",
                ("{\"version\":" + london.getInt("version") + ",\"maxRows\":4}").getBytes()));
        assertThat(updated.getBoolean("active")).isTrue();
        assertThat(updated.getInt("maxRows")).isEqualTo(4);

        ApiError bad = org.assertj.core.api.Assertions.catchThrowableOfType(ApiError.class,
                () -> resource.getCommute(id, "Mars/Olympus"));
        assertThat(bad.status()).isEqualTo(400);
    }

    private static JsonObject body(jakarta.ws.rs.core.Response response) {
        assertThat(response.getStatus()).isBetween(200, 201);
        try (var reader = Json.createReader(new StringReader(String.valueOf(response.getEntity())))) {
            return reader.readObject();
        }
    }

    /** M9 final review: the limit is counted under a lock row, concurrent creates cannot pass it. */
    @Test
    void concurrentCreatesNeverExceedTheLimit() throws Exception {
        for (int i = 0; i < CommuteService.MAX_COMMUTES - 2; i++) {
            commute("{\"name\":\"C" + i + "\",\"providerId\":\"" + providerId + "\",\"stopId\":\"s\",\"stopName\":\"s\"}");
        }
        ExecutorService callers = Executors.newFixedThreadPool(8);
        java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(8);
        try {
            List<Future<Boolean>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 8; i++) {
                int n = i;
                results.add(callers.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        commute("{\"name\":\"R" + n + "\",\"providerId\":\"" + providerId
                                + "\",\"stopId\":\"s\",\"stopName\":\"s\"}");
                        return true;
                    } catch (ApiError e) {
                        assertThat(e.code()).isEqualTo("limit_reached");
                        return false;
                    }
                }));
            }
            int created = 0;
            for (Future<Boolean> result : results) {
                created += result.get(30, TimeUnit.SECONDS) ? 1 : 0;
            }
            assertThat(created).isEqualTo(2);
            assertThat(commutes.commutes()).hasSize(CommuteService.MAX_COMMUTES);
        } finally {
            callers.shutdownNow();
        }
    }

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private CommuteRecord commute(String json) {
        return commutes.create(CommuteInput.merge(null, json(json)));
    }

    private CommuteRecord morningCommute() {
        return commute("{\"name\":\"Anna Heilbronn\",\"personIds\":[\"1\"],\"providerId\":\"" + providerId + "\","
                + "\"stopId\":\"de:08125:1438\",\"stopName\":\"Lauffen (Neckar), Bahnhof\",\"lines\":[\"MEX12\"],"
                + "\"destinations\":[\"Heilbronn\"],\"walkingMinutes\":8,\"maxRows\":3,\"leadMinutes\":10,"
                + "\"refreshMinutes\":3,\"windows\":[{\"days\":[\"MON\",\"TUE\",\"WED\",\"THU\",\"FRI\"],"
                + "\"start\":\"06:30\",\"end\":\"08:00\"}]}");
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > until) {
                throw new AssertionError("condition not reached within 10 s");
            }
            Thread.sleep(20);
        }
    }

    @Test
    void theSeededEfaBwProviderExistsAndSecretsAreEncryptedAndNeverReturned() {
        assertThat(providers.find("efa-bw")).hasValueSatisfying(p -> {
            assertThat(p.baseUrl()).hasToString("https://www.efa-bw.de/nvbw");
            assertThat(p.hasApiKey()).isFalse();
        });
        ProviderConfig db = providers.create(ProviderInput.merge(null, json("{\"name\":\"DB\",\"kind\":\"openboards\","
                + "\"clientId\":\"client-123\",\"apiKey\":\"secret-456\"}")));
        assertThat(db.id()).isEqualTo("openboards");
        assertThat(db.toString()).doesNotContain("client-123", "secret-456");
        String stored = jdbc.queryOne("SELECT api_key_enc FROM transit_provider WHERE id = 'openboards'",
                rs -> rs.getString(1)).orElseThrow();
        assertThat(stored).startsWith("enc:").doesNotContain("secret-456");
        assertThat(providers.provider("openboards").apiKey()).isEqualTo("secret-456");

        // moving the base URL to another server needs the secrets again
        assertThatThrownBy(() -> ProviderInput.merge(db, json("{\"baseUrl\":\"https://evil.example.org/x\"}")))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details()).anyMatch(d -> d.startsWith("apiKey")));
        // header injection in a key is rejected
        assertThatThrownBy(() -> ProviderInput.merge(db, json("{\"apiKey\":\"a\\r\\nX-Evil: 1\"}")))
                .isInstanceOf(ApiError.class);
        // a provider in use cannot be deleted
        morningCommute();
        assertThatThrownBy(() -> providers.delete(providerId)).isInstanceOfSatisfying(ApiError.class,
                e -> assertThat(e.code()).isEqualTo("in_use"));
    }

    @Test
    void theLongestFilterListsTheValidationAllowsAreStored() {
        // 20 entries of 100 characters each: 2019 characters joined (V1's columns held 1000 and 500: 22001, 500)
        StringBuilder list = new StringBuilder("[");
        for (int i = 0; i < 20; i++) {
            list.append(i == 0 ? "" : ",").append('"').append(String.format("%02d", i)).append("ä".repeat(98))
                    .append('"');
        }
        list.append(']');
        CommuteRecord created = commute("{\"name\":\"Lang\",\"providerId\":\"" + providerId + "\",\"stopId\":\"s\","
                + "\"destinations\":" + list + ",\"via\":" + list + ",\"lines\":" + list + ",\"platforms\":" + list
                + "}");

        CommuteRecord loaded = commutes.commute(created.id());
        assertThat(loaded.destinations()).hasSize(20).allSatisfy(value -> assertThat(value).hasSize(100));
        assertThat(loaded.via()).hasSize(20);
        assertThat(loaded.lines()).hasSize(20);
        assertThat(loaded.platforms()).hasSize(20);
    }

    @Test
    void commutesKeepPersonsWindowsAndFiltersAndAreValidated() {
        CommuteRecord created = morningCommute();
        CommuteRecord loaded = commutes.commute(created.id());
        assertThat(loaded.persons()).containsExactly(PersonRef.of(1));
        assertThat(loaded.windows()).singleElement().satisfies(w -> {
            assertThat(w.days()).isEqualTo(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
            assertThat(w.startMinute()).isEqualTo(390);
            assertThat(w.endMinute()).isEqualTo(480);
        });
        assertThat(loaded.lines()).containsExactly("MEX12");
        assertThat(loaded.destinations()).containsExactly("Heilbronn");

        CommuteRecord updated = commutes.update(created.id(), loaded.version(), CommuteInput.merge(loaded, json(
                "{\"personIds\":[\"1\",\"2\"],\"windows\":[{\"days\":[\"SAT\"],\"start\":\"22:00\",\"end\":\"24:00\"},"
                        + "{\"days\":[\"SUN\"],\"start\":\"23:00\",\"end\":\"01:00\"}],\"products\":[\"bus\",\"regional\"]}")));
        assertThat(updated.persons()).containsExactly(PersonRef.of(1), PersonRef.of(2));
        assertThat(updated.windows()).hasSize(2);
        assertThat(updated.windows().get(0).endsAtMidnight()).isTrue();
        assertThat(updated.name()).isEqualTo("Anna Heilbronn");

        assertThatThrownBy(() -> CommuteInput.merge(null, json("{\"name\":\"x\",\"stopId\":\"s\",\"windows\":["
                + "{\"days\":[],\"start\":\"25:00\",\"end\":\"06:00\"}],\"walkingMinutes\":999}")))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details()).hasSizeGreaterThanOrEqualTo(3));
        assertThatThrownBy(() -> commutes.create(CommuteInput.merge(null, json("{\"name\":\"x\",\"stopId\":\"s\","
                + "\"personIds\":[\"77\"],\"providerId\":\"nope\"}"))))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details()).hasSize(2));
    }

    @Test
    void deletingAPersonMakesCommutesSharedOrDeletesTheirOwn() {
        CommuteRecord annaOnly = morningCommute();
        CommuteRecord both = commute("{\"name\":\"Beide\",\"personIds\":[\"1\",\"2\"],\"providerId\":\"" + providerId
                + "\",\"stopId\":\"de:08125:1438\"}");
        assertThat(hook.usage(1)).singleElement().satisfies(u -> assertThat(u.count()).isEqualTo(2));

        tx.call(() -> {
            hook.onPersonDeleted(1, PersonDeletionPolicy.MOVE_TO_SHARED);
            return null;
        });
        assertThat(commutes.commute(annaOnly.id()).shared()).isTrue();
        assertThat(commutes.commute(both.id()).persons()).containsExactly(PersonRef.of(2));

        CommuteRecord benOnly = commute("{\"name\":\"Ben\",\"personIds\":[\"2\"],\"providerId\":\"" + providerId
                + "\",\"stopId\":\"de:08125:1438\"}");
        tx.call(() -> {
            hook.onPersonDeleted(2, PersonDeletionPolicy.DELETE_ITEMS);
            return null;
        });
        assertThat(commutes.find(benOnly.id())).isEmpty();
        assertThat(commutes.find(both.id())).as("was Ben's alone after Anna left").isEmpty();
        assertThat(commutes.find(annaOnly.id())).isPresent();
    }

    @Test
    void insideTheLeadTimeThePrefetchFetchesInTheBackgroundAndTheWidgetRendersTheCache() throws Exception {
        CommuteRecord commute = morningCommute();
        assertThat(runtime.prefetchNow()).as("06:25 is inside the 10 min lead time").isEqualTo(1);
        await(() -> runtime.view(commute, BERLIN, clock.instant()) instanceof CommuteView.Board board
                && board.snapshot().hasData());
        assertThat(stub.departureRequests()).hasSize(1);
        assertThat(stub.departureRequests().getFirst()).contains("name_dm=de:08125:1438").contains("useRealtime=1");
        assertThat(status.last()).containsEntry(TransitRuntime.sourceId(providerId), "ok");
        assertThat(runtime.providerStatus(providerId).lastSuccess()).isEqualTo(MONDAY_0625);

        clock.set(MONDAY_0625.plus(Duration.ofMinutes(10))); // 06:35, inside the window
        CommuteView.Board board = (CommuteView.Board) runtime.view(commute, BERLIN, clock.instant());
        assertThat(board.active()).isTrue();
        // fixture: MEX12 06:45 towards Heilbronn, platform 2; leave = 06:45 - 8 min - 06:35 = 2 min
        assertThat(board.rows()).isNotEmpty();
        assertThat(board.rows().getFirst().departure().lineNumber()).isEqualTo("MEX12");
        assertThat(board.rows().getFirst().leave().minutes()).isEqualTo(2);

        RenderContext ctx = RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, BERLIN, null,
                null)).clock(Clock.fixed(clock.instant(), ZoneOffset.UTC)).build();
        BufferedImage image = new BufferedImage(800, 400, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 800, 400);
        widget.render(g, new Rectangle(0, 0, 800, 400), widget.configSchema().resolve(json("{}")), ctx);
        g.dispose();
        assertThat(ctx.dataReports()).singleElement().satisfies(r -> assertThat(r.sourceId()).isEqualTo("transit"));
        assertThat(widget.configSchema().toJson().toString()).contains("Anna Heilbronn");
    }

    @Test
    void outsideWindowsAndLeadTimesNothingIsFetched() throws Exception {
        CommuteRecord commute = morningCommute();
        for (Instant at : List.of(Instant.parse("2026-12-07T05:19:00Z"), // 06:19, before the lead time
                Instant.parse("2026-12-07T07:00:00Z"), // 08:00, window end (exclusive)
                Instant.parse("2026-12-05T05:35:00Z"))) { // Saturday 06:35
            clock.set(at);
            assertThat(runtime.prefetchNow()).as(at.toString()).isZero();
            assertThat(runtime.view(commute, BERLIN, at)).isInstanceOf(CommuteView.Inactive.class);
        }
        Thread.sleep(200);
        assertThat(stub.requests()).isEmpty();
    }

    @Test
    void onlyCommutesThatSomeWidgetShowsArePrefetchedInTheZonesOfTheirTargets() throws Exception {
        CommuteRecord shown = morningCommute();
        CommuteRecord hidden = commute("{\"name\":\"Ben Stuttgart\",\"personIds\":[\"2\"],\"providerId\":\""
                + providerId + "\",\"stopId\":\"de:08125:9999\",\"leadMinutes\":10,\"windows\":[{\"days\":"
                + "[\"MON\"],\"start\":\"06:30\",\"end\":\"08:00\"}]}");
        layouts.set(List.of(new dev.inkboard.spi.schedule.TargetLayouts.TargetWidgets("kitchen", BERLIN,
                List.of(new PlacedWidget(DeparturesWidget.ID, json("{\"commutes\":[\"" + shown.id() + "\"]}")),
                        new PlacedWidget("core.clock", json("{}")))),
                new dev.inkboard.spi.schedule.TargetLayouts.TargetWidgets("hall", ZoneId.of("Asia/Tokyo"),
                        List.of(new PlacedWidget("core.clock", json("{}")))),
                // Ben's commute is shown only on a Tokyo target: 06:25 Berlin is 14:25 there, outside its window
                new dev.inkboard.spi.schedule.TargetLayouts.TargetWidgets("tokyo", ZoneId.of("Asia/Tokyo"),
                        List.of(new PlacedWidget(DeparturesWidget.ID,
                                json("{\"commutes\":[\"" + hidden.id() + "\"]}"))))));
        runtime.layoutsChanged();

        TransitRuntime.Shown result = runtime.shown();
        assertThat(result.commutes()).extracting(c -> c.id())
                .containsExactly(Long.toString(shown.id()), Long.toString(hidden.id()));
        assertThat(result.zones()).as("only targets showing departures; no built-in default zone")
                .containsExactly(BERLIN, ZoneId.of("Asia/Tokyo"));
        assertThat(result.zonesByCommute()).as("each commute keeps the zones of the targets showing it")
                .containsValues(java.util.Set.of(BERLIN), java.util.Set.of(ZoneId.of("Asia/Tokyo")));
        assertThat(runtime.prefetchNow()).isEqualTo(1);
        await(() -> stub.departureRequests().size() == 1);
        Thread.sleep(200);
        assertThat(stub.departureRequests()).as("Ben's commute is outside its window in Tokyo, the zone of the "
                + "only target showing it, although 06:25 Berlin is inside its lead time").singleElement()
                .asString().contains("de:08125:1438").doesNotContain("9999");
        assertThat(hidden.enabled()).isTrue();

        // no target shows departures: nothing at all, not even in Europe/Berlin
        layouts.set(List.of());
        runtime.layoutsChanged();
        clock.set(MONDAY_0625.plus(Duration.ofMinutes(5)));
        assertThat(runtime.shown().zones()).isEmpty();
        assertThat(runtime.prefetchNow()).isZero();
    }

    @Test
    void theLayoutsAreReadAtMostOncePerMinute() {
        morningCommute();
        int before = layouts.reads();
        runtime.prefetchNow();
        runtime.prefetchNow();
        runtime.zones();
        assertThat(layouts.reads() - before).isEqualTo(1);
    }

    @Test
    void aFailingProviderBacksOffExponentiallyAndResetsOnSuccess() throws Exception {
        CommuteRecord commute = morningCommute();
        stub.status(503);
        Instant start = MONDAY_0625.plus(Duration.ofMinutes(10)); // 06:35, inside the window
        clock.set(start);
        // a tick every minute (+1 s): 1st failure (06:35:00) -> pause 1 min, 2nd (06:36:01) -> 2 min,
        // 3rd (06:38:01) -> 4 min, so 06:39:01 and 06:40:01 ask nobody
        int[] expectedRequests = {1, 2, 2, 3, 3, 3};
        for (int minute = 0; minute < expectedRequests.length; minute++) {
            clock.set(start.plus(Duration.ofMinutes(minute)).plusSeconds(minute == 0 ? 0 : 1));
            runtime.prefetchNow();
            int expected = expectedRequests[minute];
            await(() -> stub.departureRequests().size() >= expected && !runtime.refreshing(providerId,
                    "de:08125:1438"));
            assertThat(stub.departureRequests()).as("minute " + minute).hasSize(expected);
            runtime.view(commute, BERLIN, clock.instant()); // renders do not bypass the backoff
            Thread.sleep(50);
            assertThat(stub.departureRequests()).as("render at minute " + minute).hasSize(expected);
        }
        assertThat(runtime.backoff(providerId)).hasValueSatisfying(b -> assertThat(b.failures()).isEqualTo(3));

        stub.status(200);
        clock.set(start.plus(Duration.ofMinutes(10)));
        runtime.prefetchNow();
        await(() -> runtime.view(commute, BERLIN, clock.instant()) instanceof CommuteView.Board board
                && board.snapshot().error() == null && board.snapshot().hasData());
        assertThat(runtime.backoff(providerId)).isEmpty();
    }

    @Test
    void aPreviewAtAnotherClockReadsTheCacheOnly() throws Exception {
        CommuteRecord commute = morningCommute();
        clock.set(Instant.parse("2026-12-07T12:00:00Z")); // 13:00, outside every window
        CommuteView view = runtime.view(commute, BERLIN, Instant.parse("2026-12-07T05:35:00Z")); // ?at=06:35
        assertThat(view).isInstanceOf(CommuteView.Board.class);
        Thread.sleep(200);
        assertThat(stub.requests()).as("a preview at 06:35 while it is 13:00 must not fetch").isEmpty();
    }

    @Test
    void aFailingProviderIsRecordedAndRenderedAsDataNotAsAnException() throws Exception {
        CommuteRecord commute = morningCommute();
        stub.status(503);
        runtime.prefetchNow();
        await(() -> runtime.view(commute, BERLIN, clock.instant()) instanceof CommuteView.Board board
                && board.snapshot().failed());
        CommuteView.Board board = (CommuteView.Board) runtime.view(commute, BERLIN, clock.instant());
        assertThat(board.snapshot().error().getMessage()).contains("503");
        assertThat(status.last().get(TransitRuntime.sourceId(providerId))).startsWith("failed:").contains("503");
        assertThat(runtime.providerStatus(providerId).failing()).isTrue();
    }

    @Test
    void stopSearchGoesThroughTheProviderAndPreviewFetchesNow() {
        List<Stop> stops = runtime.searchStops(providerId, "Lauffen");
        assertThat(stops).extracting(Stop::id).contains("de:08125:1438");
        assertThatThrownBy(() -> runtime.searchStops("unknown", "Lauffen"))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.NOT_CONFIGURED));

        DepartureSnapshot snapshot = runtime.fetchNow(providerId, "de:08125:1438");
        assertThat(snapshot.departures()).hasSize(30);
    }

    @Test
    void refreshWindowsCoverTheWindowsPlusLeadTimeOfShownCommutesOnly() {
        CommuteRecord commute = morningCommute();
        assertThat(refreshWindows.refreshWindows(List.of(new PlacedWidget("calendar.agenda", json("{}"))), BERLIN))
                .isEmpty();
        List<RefreshWindow> windows = refreshWindows.refreshWindows(
                List.of(new PlacedWidget(DeparturesWidget.ID, json("{}"))), BERLIN);
        assertThat(windows).containsExactlyInAnyOrder(
                new RefreshWindow(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), 390, 480, 3),
                new RefreshWindow(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), 380, 390, 3));
        assertThat(refreshWindows.refreshWindows(List.of(new PlacedWidget(DeparturesWidget.ID,
                json("{\"commutes\":[\"" + (commute.id() + 1) + "\"]}"))), BERLIN)).isEmpty();
    }
}
