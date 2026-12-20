package dev.inkboard.waste.refresh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.testsupport.TestPostgres;
import dev.inkboard.waste.WasteModule;
import dev.inkboard.waste.config.ManualEntry;
import dev.inkboard.waste.config.WasteConfig;
import dev.inkboard.waste.config.WasteRules;
import dev.inkboard.waste.store.FetchState;
import dev.inkboard.waste.store.StoredPickup;
import dev.inkboard.waste.store.WasteStore;
import dev.inkboard.waste.subscription.Subscription;
import dev.inkboard.waste.subscription.SubscriptionInput;
import dev.inkboard.waste.subscription.SubscriptionService;
import dev.inkboard.waste.testsupport.ComponentDoubles;
import dev.inkboard.waste.testsupport.Fixtures;
import dev.inkboard.waste.testsupport.ScriptedWasteHttp;
import dev.inkboard.waste.type.WasteRule;
import dev.inkboard.waste.type.WasteType;
import dev.inkboard.waste.web.WasteResource;
import dev.inkboard.waste.widget.DbWasteSource;
import dev.inkboard.waste.widget.UpcomingPickups;
import dev.inkboard.waste.widget.WasteData;
import dev.inkboard.waste.widget.WasteNextWidget;
import dev.inkboard.waste.widget.WasteSource;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import jakarta.ws.rs.core.Response;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.JaxbPersistenceFactory;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The waste module as an ApplicationComposer application: real CDI, JTA, the module's OpenJPA persistence unit and
 * Flyway migration on PostgreSQL (TestPostgres), the real store/rules/config/refresher/resource and widget, a scripted
 * HTTP stack with the fixture feed instead of the network.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class WasteComponentTest {

    @Module
    @Classes(cdi = true, value = {
            WasteModule.class, SubscriptionService.class, WasteStore.class, WasteRules.class, WasteConfig.class,
            WasteRefresher.class, ConnectionTester.class, ParseGate.class, WasteSettings.class, DbWasteSource.class,
            WasteNextWidget.class, WasteResource.class,
            ComponentDoubles.Infrastructure.class, ComponentDoubles.TestClock.class, ComponentDoubles.FakeCipher.class,
            ComponentDoubles.MemorySettings.class, ComponentDoubles.RecordingStatus.class,
            ComponentDoubles.SimplePreviews.class, ScriptedWasteHttp.class})
    public WebApp app() {
        return new WebApp().contextRoot("waste");
    }

    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                WasteModule.class.getResource("/META-INF/persistence.xml"));
    }

    @Configuration
    public Properties configuration() {
        return TestPostgres.database(getClass()).openEjbProperties();
    }

    @Inject
    private ComponentDoubles.Infrastructure infrastructure;
    @Inject
    private Jdbc jdbc;
    @Inject
    private ComponentDoubles.TestClock clock;
    @Inject
    private ScriptedWasteHttp http;
    @Inject
    private ComponentDoubles.RecordingStatus status;
    @Inject
    private ComponentDoubles.MemorySettings settingsStore;
    @Inject
    private SubscriptionService subscriptions;
    @Inject
    private WasteStore store;
    @Inject
    private WasteRules rules;
    @Inject
    private WasteConfig config;
    @Inject
    private WasteRefresher refresher;
    @Inject
    private WasteSource source;
    @Inject
    private WasteResource resource;

    @BeforeEach
    void clean() throws Exception {
        assertThat(refresher.awaitIdle(Duration.ofSeconds(30))).as("refreshes of the previous test").isTrue();
        infrastructure.migrate();
        http.reset();
        jdbc.update("DELETE FROM waste_subscription");
        jdbc.update("DELETE FROM waste_manual_entry");
        jdbc.update("UPDATE waste_type_setting SET hidden = FALSE, label = NULL");
        WasteRules.RuleSet current = rules.current();
        rules.replace(current.revision(), WasteRule.DEFAULTS);
        settingsStore.remove(WasteSettings.ZONE_KEY);
        clock.set(Instant.parse("2026-12-14T09:00:00Z"));
        status.last().clear();
    }

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private static byte[] body(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static JsonObject entity(Response response) {
        return json((String) response.getEntity());
    }

    private Subscription create(String json) {
        return subscriptions.create(SubscriptionInput.merge(null, json(json)));
    }

    private Subscription musterstadt() {
        return create("{\"name\":\"Musterstadt\",\"url\":\"https://abfall.example/ical/7.ics?key=geheim\"}");
    }

    @Test
    void theMigrationSeedsTheDefaultRulesAndOneSettingPerType() {
        assertThat(rules.rules()).isEqualTo(WasteRule.DEFAULTS);
        assertThat(config.typeSettings()).hasSize(WasteType.values().length);
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM waste_type_setting", rows -> rows.getInt(1)))
                .contains(WasteType.values().length);
    }

    @Test
    void urlAndPasswordAreStoredEncrypted() {
        Subscription created = create("{\"name\":\"Abfall\",\"url\":\"webcal://abfall.example/k.ics?key=geheim\","
                + "\"username\":\"anna\",\"password\":\"pässwort\"}");
        Map<String, String> row = jdbc.queryOne("SELECT url_enc, password_enc FROM waste_subscription WHERE id = ?",
                rows -> Map.of("url", rows.getString(1), "password", rows.getString(2)), created.id()).orElseThrow();
        assertThat(row.get("url")).startsWith("enc:").doesNotContain("abfall.example");
        assertThat(row.get("password")).startsWith("enc:").doesNotContain("pässwort");
        assertThat(created.url().toString()).isEqualTo("https://abfall.example/k.ics?key=geheim");
        assertThat(created.refreshHours()).isEqualTo(SubscriptionInput.DEFAULT_REFRESH_HOURS);
        assertThat(created.toString()).doesNotContain("pässwort", "geheim");
        JsonObject listed = Json.createReader(new StringReader((String) resource.list().getEntity())).readArray()
                .getJsonObject(0);
        assertThat(listed.getBoolean("hasPassword")).isTrue();
        assertThat(listed.toString()).doesNotContain("pässwort");
    }

    @Test
    void invalidInputIsRejectedWithFieldDetails() {
        assertThatThrownBy(() -> create("{\"name\":\" \",\"url\":\"ftp://x/y\",\"username\":\"a:b\","
                + "\"refreshHours\":0}")).isInstanceOfSatisfying(ApiError.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.details()).anyMatch(d -> d.startsWith("name:")).anyMatch(d -> d.startsWith("url:"))
                            .anyMatch(d -> d.startsWith("username:")).anyMatch(d -> d.startsWith("refreshHours:"));
                });
    }

    @Test
    void aStoredPasswordIsNotSentToAnotherServerWithoutTypingItAgain() {
        Subscription created = create("{\"name\":\"A\",\"url\":\"https://a.example/x.ics\",\"username\":\"u\","
                + "\"password\":\"geheim\"}");
        assertThatThrownBy(() -> subscriptions.update(created.id(), SubscriptionInput.merge(created,
                json("{\"url\":\"https://evil.example/x.ics\"}")))).isInstanceOf(ApiError.class);
        SubscriptionService.Updated moved = subscriptions.update(created.id(), SubscriptionInput.merge(created,
                json("{\"url\":\"https://evil.example/x.ics\",\"password\":\"neu\"}")));
        assertThat(moved.fetchChanged()).isTrue();
        assertThat(moved.subscription().fetchRevision()).isEqualTo(created.fetchRevision() + 1);
    }

    @Test
    void aRefreshStoresThePickupsAndTheWidgetReadsThem() {
        Subscription sub = musterstadt();
        http.ics("\"v1\"", Fixtures.text("musterstadt.ics"));

        assertThat(refresher.refreshNow(sub.id())).isEqualTo(WasteRefresher.Result.UPDATED);

        FetchState state = store.state(sub.id());
        assertThat(state.hasData()).isTrue();
        assertThat(state.etag()).isEqualTo("\"v1\"");
        assertThat(state.windowFrom()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(state.windowZone()).isEqualTo("Europe/Berlin");
        assertThat(status.last()).containsEntry(sub.sourceId(), "ok");
        assertThat(status.next()).as("next fetch on the status page: one interval later")
                .containsEntry(sub.sourceId(), state.lastAttempt().plus(Duration.ofHours(sub.refreshHours())));
        List<StoredPickup> pickups = store.pickups(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 31));
        assertThat(pickups).extracting(p -> p.date() + " " + p.summary()).contains(
                "2026-12-22 Glas, Depotcontainer", "2026-12-23 Restmüll (verschoben wegen Feiertag)",
                "2026-12-28 Sperrmüll (angemeldet)", "2026-12-30 Gelber Sack / Gelbe Tonne")
                .doesNotContain("2026-12-22 Restmüll");

        WasteData data = source.read(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 31));
        List<UpcomingPickups.Day> days = UpcomingPickups.days(data, LocalDate.of(2026, 12, 14),
                LocalDate.of(2026, 12, 31), Set.of(), Locale.GERMAN);
        assertThat(days).filteredOn(day -> day.date().equals(LocalDate.of(2026, 12, 23))).singleElement()
                .satisfies(day -> assertThat(day.items()).extracting(UpcomingPickups.Item::type)
                        .containsExactly(WasteType.RESIDUAL, WasteType.PAPER));
        assertThat(days).filteredOn(day -> day.date().equals(LocalDate.of(2026, 12, 31))).singleElement()
                .satisfies(day -> assertThat(day.labels()).isEqualTo("Rathaus geschlossen"));
    }

    @Test
    void notModifiedKeepsTheDataAndSendsTheValidator() {
        Subscription sub = musterstadt();
        http.ics("\"v1\"", Fixtures.text("musterstadt.ics"));
        refresher.refreshNow(sub.id());
        http.then(304, Map.of(), "");
        clock.set(Instant.parse("2026-12-15T10:00:00Z"));

        assertThat(refresher.refreshNow(sub.id())).isEqualTo(WasteRefresher.Result.UNCHANGED);

        assertThat(http.requests().get(1).header("If-None-Match")).isEqualTo("\"v1\"");
        FetchState state = store.state(sub.id());
        assertThat(state.lastSuccess()).isEqualTo(Instant.parse("2026-12-15T10:00:00Z"));
        assertThat(state.dataFetchedAt()).isEqualTo(Instant.parse("2026-12-14T09:00:00Z"));
        assertThat(state.pickupCount()).isPositive();
    }

    @Test
    void aFailureKeepsTheStoredPickupsAndIsReported() {
        Subscription sub = musterstadt();
        http.ics(null, Fixtures.text("musterstadt.ics"));
        refresher.refreshNow(sub.id());
        int before = store.state(sub.id()).pickupCount();
        http.then(request -> {
            throw new OutboundHttpException(OutboundHttpException.Kind.TIMEOUT, "GET https://abfall.example/… timed out");
        });

        assertThat(refresher.refreshNow(sub.id())).isEqualTo(WasteRefresher.Result.FAILED);

        FetchState state = store.state(sub.id());
        assertThat(state.failing()).isTrue();
        assertThat(state.lastErrorCode()).isEqualTo("TIMEOUT");
        assertThat(state.pickupCount()).isEqualTo(before);
        assertThat(state.lastError()).doesNotContain("geheim");
        assertThat(status.last().get(sub.sourceId())).startsWith("failed");
        assertThat(store.pickups(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 31))).isNotEmpty();
    }

    /** A valid but empty calendar after one with events is suspicious: the known pickups stay, a failure is shown. */
    @Test
    void anEmptyCalendarDoesNotWipeTheKnownPickups() {
        Subscription sub = musterstadt();
        http.ics("\"v1\"", Fixtures.text("musterstadt.ics"));
        refresher.refreshNow(sub.id());
        FetchState before = store.state(sub.id());
        http.ics("\"v2\"", "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Test//EN\r\nEND:VCALENDAR\r\n");
        clock.set(Instant.parse("2026-12-15T10:00:00Z"));

        assertThat(refresher.refreshNow(sub.id())).isEqualTo(WasteRefresher.Result.FAILED);

        FetchState state = store.state(sub.id());
        assertThat(state.failing()).isTrue();
        assertThat(state.lastErrorCode()).isEqualTo("EMPTY_FEED");
        assertThat(state.pickupCount()).isEqualTo(before.pickupCount()).isPositive();
        assertThat(state.etag()).isEqualTo("\"v1\"");
        assertThat(state.dataFetchedAt()).isEqualTo(before.dataFetchedAt());
        assertThat(status.last().get(sub.sourceId())).startsWith("failed");
        assertThat(store.pickups(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 31))).isNotEmpty();
    }

    @Test
    void anHtmlAnswerIsAFailureWithoutData() {
        Subscription sub = musterstadt();
        http.then(200, Map.of("Content-Type", List.of("text/html")), Fixtures.text("not-ical.html"));
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(WasteRefresher.Result.FAILED);
        assertThat(store.state(sub.id()).lastErrorCode()).isEqualTo("INVALID_RESPONSE");
        assertThat(store.state(sub.id()).hasData()).isFalse();
    }

    @Test
    void changingTheUrlForgetsTheOldPickups() {
        Subscription sub = musterstadt();
        http.ics(null, Fixtures.text("musterstadt.ics"));
        refresher.refreshNow(sub.id());
        assertThat(store.state(sub.id()).hasData()).isTrue();
        http.ics(null, "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n");

        Response response = resource.update(Long.toString(sub.id()),
                body("{\"url\":\"https://abfall.example/ical/9.ics\"}"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(store.pickups(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31))).allMatch(p ->
                p.subscriptionId() != sub.id());
    }

    @Test
    void aRefreshOfAnOutdatedRevisionStoresNothing() throws Exception {
        Subscription sub = musterstadt();
        assertThat(store.storeFetched(sub.id(), sub.fetchRevision() + 1, "BEGIN:VCALENDAR",
                dev.inkboard.waste.ical.PickupExpander.parse(Fixtures.text("musterstadt.ics"),
                        LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 31), java.time.ZoneId.of("Europe/Berlin")),
                java.time.ZoneId.of("Europe/Berlin"), null, null, clock.instant())).isFalse();
        assertThat(store.state(sub.id())).isEqualTo(FetchState.NONE);
    }

    @Test
    void rulesAreReplacedWithOptimisticConcurrency() {
        WasteRules.RuleSet current = rules.current();
        Response ok = resource.putRules(body("{\"revision\":" + current.revision()
                + ",\"rules\":[{\"keyword\":\"Tonne A\",\"type\":\"residual\"},{\"keyword\":\"Wertstoff\","
                + "\"type\":\"packaging\"}]}"));
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(entity(ok).getInt("revision")).isEqualTo(current.revision() + 1);
        assertThat(rules.rules()).extracting(WasteRule::keyword).containsExactly("Tonne A", "Wertstoff");

        assertThatThrownBy(() -> resource.putRules(body("{\"revision\":" + current.revision()
                + ",\"rules\":[]}"))).isInstanceOfSatisfying(ApiError.class,
                        e -> assertThat(e.status()).isEqualTo(409));
        assertThatThrownBy(() -> resource.putRules(body("{\"revision\":" + (current.revision() + 1)
                + ",\"rules\":[{\"keyword\":\"--\",\"type\":\"residual\"},{\"keyword\":\"x\",\"type\":\"other\"}]}")))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details()).hasSize(2));

        Response reset = resource.resetRules(body("{\"revision\":" + (current.revision() + 1) + "}"));
        assertThat(reset.getStatus()).isEqualTo(200);
        assertThat(rules.rules()).isEqualTo(WasteRule.DEFAULTS);
    }

    @Test
    void manualEntriesTypesAndTheUpcomingList() {
        Response created = resource.createEntry(body("{\"date\":\"2026-12-16\",\"type\":\"bulky\","
                + "\"note\":\"Sofa\"}"));
        assertThat(created.getStatus()).isEqualTo(201);
        resource.createEntry(body("{\"date\":\"2026-12-17\",\"type\":\"other\",\"note\":\"Elektroschrott\"}"));
        assertThatThrownBy(() -> resource.createEntry(body("{\"date\":\"2026-02-30\",\"type\":\"x\"}")))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details()).hasSize(2));
        assertThatThrownBy(() -> resource.createEntry(body("{\"date\":\"2026-12-18\",\"type\":\"other\"}")))
                .isInstanceOf(ApiError.class);

        resource.putType("bulky", body("{\"label\":\"Sperrgut\"}"));
        JsonObject upcoming = entity(resource.upcoming("7", "de"));
        assertThat(upcoming.getString("today")).isEqualTo("2026-12-14");
        JsonArray days = upcoming.getJsonArray("days");
        assertThat(days).hasSize(2);
        assertThat(days.getJsonObject(0).getString("relative")).isEqualTo("Mi 16.12.");
        assertThat(days.getJsonObject(0).getJsonArray("items").getJsonObject(0).getString("label"))
                .isEqualTo("Sperrgut");
        assertThat(days.getJsonObject(1).getJsonArray("items").getJsonObject(0).getString("label"))
                .isEqualTo("Elektroschrott");

        resource.putType("bulky", body("{\"hidden\":true}"));
        assertThat(entity(resource.upcoming("7", "de")).getJsonArray("days")).hasSize(1);

        long id = Long.parseLong(entity(created).getString("id"));
        resource.deleteEntry(Long.toString(id));
        resource.deleteEntry(Long.toString(id));
        assertThat(config.entries()).extracting(ManualEntry::note).containsExactly("Elektroschrott");
    }

    @Test
    void theConnectionTestShowsTheNextPickupsAndRefusesABadUrl() {
        http.ics(null, Fixtures.text("musterstadt.ics"));
        JsonObject result = entity(resource.test(body("{\"url\":\"https://abfall.example/t.ics\"}")));
        assertThat(result.getBoolean("ok")).isTrue();
        assertThat(result.getInt("pickupCount")).isPositive();
        JsonObject first = result.getJsonArray("next").getJsonObject(0);
        assertThat(first.getString("date")).isEqualTo("2026-12-18");
        assertThat(first.getJsonArray("types").getString(0)).isEqualTo("organic");
        assertThat(result.getJsonArray("next").toString()).contains("\"residual\"");

        http.then(401, Map.of(), "");
        JsonObject denied = entity(resource.test(body("{\"url\":\"https://abfall.example/t.ics\",\"username\":\"u\","
                + "\"password\":\"p\"}")));
        assertThat(denied.getBoolean("ok")).isFalse();
        assertThat(denied.getString("code")).isEqualTo("UNAUTHORIZED");
        assertThat(denied.getInt("httpStatus")).isEqualTo(401);

        assertThatThrownBy(() -> resource.test(body("{\"url\":\"file:///etc/passwd\"}")))
                .isInstanceOf(ApiError.class);
    }

    @Test
    void theTimezoneSettingIsValidated() {
        assertThat(entity(resource.getSettings()).getString("timezone")).isEqualTo("Europe/Berlin");
        assertThat(entity(resource.putSettings(body("{\"timezone\":\"Europe/Vienna\"}"))).getString("timezone"))
                .isEqualTo("Europe/Vienna");
        assertThatThrownBy(() -> resource.putSettings(body("{\"timezone\":\"Mars/Base\"}")))
                .isInstanceOf(ApiError.class);
    }

    @Test
    void thePreviewIsAPng() {
        Response response = resource.preview("6", "3", "large", null, "de", "2026-12-21T17:00:00Z");
        byte[] png = (byte[]) response.getEntity();
        assertThat(png).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        assertThatThrownBy(() -> resource.preview("13", "3", "huge", null, null, "yesterday"))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details()).hasSize(3));
    }

    /** The subscription JSON of the web UI names the next scheduled fetch: interval, retry delay, none if off. */
    @Test
    void theSubscriptionJsonNamesTheNextRefresh() {
        Subscription sub = create("{\"name\":\"Musterstadt\",\"url\":\"https://abfall.example/ical/7.ics\","
                + "\"refreshHours\":12}");
        String id = Long.toString(sub.id());
        assertThat(entity(resource.get(id)).isNull("nextRefresh")).as("never tried: due at once").isTrue();
        http.ics(null, Fixtures.text("musterstadt.ics"));
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(WasteRefresher.Result.UPDATED);

        JsonObject listed = Json.createReader(new StringReader((String) resource.list().getEntity())).readArray()
                .getJsonObject(0);
        assertThat(listed.getString("nextRefresh")).isEqualTo("2026-12-14T21:00:00Z");

        http.then(request -> {
            throw new OutboundHttpException(OutboundHttpException.Kind.TIMEOUT, "timed out");
        });
        clock.set(Instant.parse("2026-12-14T22:00:00Z"));
        assertThat(refresher.refreshNow(Long.parseLong(id))).isEqualTo(WasteRefresher.Result.FAILED);
        assertThat(entity(resource.get(id)).getString("nextRefresh")).as("first retry after 15 minutes")
                .isEqualTo("2026-12-14T22:15:00Z");

        JsonObject disabled = entity(resource.update(id, body("{\"enabled\":false}")));
        assertThat(disabled.isNull("nextRefresh")).isTrue();
        assertThat(disabled.getJsonObject("status").getBoolean("failing")).isTrue();
    }

    @Test
    void theTypesCarryTheShortNamesOfNarrowWidgets() {
        JsonArray list = Json.createReader(new StringReader((String) resource.getTypes().getEntity())).readArray();
        JsonObject packaging = list.stream().map(JsonValue::asJsonObject)
                .filter(type -> type.getString("id").equals("packaging")).findFirst().orElseThrow();
        assertThat(packaging.getJsonObject("shortName").getString("de")).isEqualTo("Gelb");
        assertThat(packaging.getJsonObject("shortName").getString("en")).isNotBlank();
        assertThat(packaging.getJsonObject("name").getString("de")).isEqualTo("Gelber Sack");
        assertThat(list).hasSize(WasteType.values().length);
    }

    @Test
    void dueAndReexpansionRules() {
        FetchState never = FetchState.NONE;
        Instant now = Instant.parse("2026-12-14T09:00:00Z");
        assertThat(WasteRefresher.due(never, 24, now)).isTrue();
        FetchState fresh = new FetchState(null, null, now.minusSeconds(3600), now.minusSeconds(3600), null, null, null,
                0, now, LocalDate.of(2026, 12, 7), LocalDate.of(2028, 1, 1), "Europe/Berlin", 1, 1, 0, List.of());
        assertThat(WasteRefresher.due(fresh, 24, now)).isFalse();
        assertThat(WasteRefresher.due(fresh, 1, now)).isTrue();
        FetchState failing = new FetchState(null, null, now.minusSeconds(20 * 60), null, now.minusSeconds(20 * 60),
                "x", "TIMEOUT", 1, null, null, null, null, 0, 0, 0, List.of());
        assertThat(WasteRefresher.due(failing, 24, now)).isTrue();
        assertThat(WasteRefresher.nextAttempt(never, 24, now)).isEqualTo(now);
        assertThat(WasteRefresher.nextAttempt(fresh, 24, now)).isEqualTo(now.minusSeconds(3600).plus(Duration.ofHours(24)));
        assertThat(WasteRefresher.nextAttempt(failing, 24, now)).as("first retry delay after one failure")
                .isEqualTo(now.minusSeconds(20 * 60).plus(WasteRefresher.FIRST_RETRY));
        WasteSettings.Window window = WasteSettings.window(now, java.time.ZoneId.of("Europe/Berlin"));
        assertThat(WasteRefresher.needsReexpansion(fresh, window, java.time.ZoneId.of("Europe/Berlin"))).isFalse();
        assertThat(WasteRefresher.needsReexpansion(fresh, window, java.time.ZoneId.of("UTC"))).isTrue();
        WasteSettings.Window later = WasteSettings.window(now.plus(Duration.ofDays(7)),
                java.time.ZoneId.of("Europe/Berlin"));
        assertThat(WasteRefresher.needsReexpansion(fresh, later, java.time.ZoneId.of("Europe/Berlin"))).isTrue();
    }
}
