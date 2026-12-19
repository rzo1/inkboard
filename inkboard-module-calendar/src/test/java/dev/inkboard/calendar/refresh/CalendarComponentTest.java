package dev.inkboard.calendar.refresh;

import static org.assertj.core.api.Assertions.assertThat;
import dev.inkboard.testsupport.TestPostgres;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.calendar.CalendarModule;
import dev.inkboard.calendar.cache.CalendarStore;
import dev.inkboard.calendar.cache.FetchState;
import dev.inkboard.calendar.cache.SubscriptionView;
import dev.inkboard.calendar.http.CalendarHttpResponse;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.subscription.CalendarPersonHook;
import dev.inkboard.calendar.subscription.Subscription;
import dev.inkboard.calendar.subscription.SubscriptionInput;
import dev.inkboard.calendar.subscription.SubscriptionService;
import dev.inkboard.calendar.testsupport.ComponentDoubles;
import dev.inkboard.calendar.testsupport.Fixtures;
import dev.inkboard.calendar.widget.AgendaWidget;
import dev.inkboard.calendar.widget.TodayWidget;
import dev.inkboard.calendar.widget.WeekWidget;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.web.ApiError;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.ArrayList;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Properties;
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
 * The calendar module as an ApplicationComposer application: real CDI, JTA, the module's OpenJPA
 * persistence unit and Flyway migrations on PostgreSQL (TestPostgres), the real store/refresher/person hook, a
 * scripted HTTP stack with the fixtures (ICS weekly series with EXDATE across DST, all-day events,
 * SOGo multistatus) instead of the network.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class CalendarComponentTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Map<String, List<String>> ICS = Map.of("Content-Type", List.of("text/calendar"));

    @Module
    @Classes(cdi = true, value = {
            CalendarModule.class, SubscriptionService.class, CalendarStore.class, CalendarRefresher.class,
            ConnectionTester.class, ParseGate.class, CalendarSettings.class, CalendarPersonHook.class,
            AgendaWidget.class, TodayWidget.class, WeekWidget.class,
            dev.inkboard.calendar.web.CalendarResource.class,
            ComponentDoubles.Infrastructure.class, ComponentDoubles.TestClock.class, ComponentDoubles.FakeCipher.class,
            ComponentDoubles.MemorySettings.class, ComponentDoubles.RecordingStatus.class,
            ComponentDoubles.Persons.class, ComponentDoubles.ScriptedHttp.class, ComponentDoubles.Tx.class})
    public WebApp app() {
        return new WebApp().contextRoot("calendar");
    }

    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                CalendarModule.class.getResource("/META-INF/persistence.xml"));
    }

    @Configuration
    public Properties configuration() {
        // one PostgreSQL database per test class (one server per test JVM, see TestPostgres)
        Properties p = TestPostgres.database(getClass()).openEjbProperties();
        return p;
    }

    @Inject
    private ComponentDoubles.Infrastructure infrastructure;
    @Inject
    private Jdbc jdbc;
    @Inject
    private ComponentDoubles.TestClock clock;
    @Inject
    private ComponentDoubles.ScriptedHttp http;
    @Inject
    private ComponentDoubles.RecordingStatus status;
    @Inject
    private ComponentDoubles.Tx tx;
    @Inject
    private SubscriptionService subscriptions;
    @Inject
    private CalendarStore store;
    @Inject
    private CalendarRefresher refresher;
    @Inject
    private CalendarPersonHook hook;
    @Inject
    private ConnectionTester tester;

    @Inject
    private ParseGate gate;

    @Inject
    private dev.inkboard.calendar.web.CalendarResource resource;

    @BeforeEach
    void clean() throws Exception {
        assertThat(refresher.awaitIdle(Duration.ofSeconds(30))).as("refreshes of the previous test").isTrue();
        infrastructure.migrate();
        http.reset();
        jdbc.update("DELETE FROM calendar_subscription");
        jdbc.update("DELETE FROM core_person");
        jdbc.update("INSERT INTO core_person (id, name) VALUES (1, 'Anna'), (2, 'Ben')");
        clock.set(Instant.parse("2026-12-01T09:00:00Z"));
    }

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private Subscription create(String json) {
        return subscriptions.create(SubscriptionInput.merge(null, json(json)));
    }

    private List<CalendarEvent> events(long id, LocalDate from, LocalDate to) {
        return store.events(List.of(id), from.atStartOfDay(BERLIN).toInstant(), to.atStartOfDay(BERLIN).toInstant(),
                BERLIN);
    }

    @Test
    void urlAndPasswordAreStoredEncryptedAndNeverInTheView() {
        Subscription created = create("{\"name\":\"Anna (SOGo)\",\"kind\":\"caldav\",\"url\":"
                + "\"https://mail.example.org/SOGo/dav/anna/Calendar/personal/\",\"username\":\"anna\","
                + "\"password\":\"app-pässwort\",\"ownerPersonId\":\"1\",\"color\":\"#3366CC\"}");

        Map<String, Object> row = jdbc.queryOne("SELECT url_enc, password_enc, username FROM calendar_subscription "
                + "WHERE id = ?", rows -> Map.<String, Object>of("url", rows.getString(1), "password",
                        rows.getString(2), "username", rows.getString(3)), created.id()).orElseThrow();
        assertThat((String) row.get("url")).startsWith("enc:").doesNotContain("example.org");
        assertThat((String) row.get("password")).startsWith("enc:").doesNotContain("pässwort");
        assertThat(subscriptions.subscription(created.id()).password()).isEqualTo("app-pässwort");
        assertThat(created.owner()).isEqualTo(PersonRef.of(1));
        assertThat(created.color()).isEqualTo("#3366cc");
        assertThat(created.toString()).doesNotContain("app-pässwort", "/SOGo/dav/anna");
        SubscriptionView view = store.subscriptions().getFirst();
        assertThat(view.tone()).isEqualTo(created.effectiveTone()).isBetween(0, 11);
        assertThat(view.state()).isEqualTo(FetchState.NONE);
    }

    @Test
    void invalidInputIsRejectedWithFieldDetails() {
        assertThatThrownBy(() -> create("{\"name\":\" \",\"kind\":\"ftp\",\"url\":\"ftp://x/y\","
                + "\"username\":\"a:b\",\"color\":\"red\",\"grayTone\":16,\"refreshMinutes\":2}"))
                .isInstanceOfSatisfying(ApiError.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.details()).anyMatch(d -> d.startsWith("name:")).anyMatch(d -> d.startsWith("kind:"))
                            .anyMatch(d -> d.startsWith("url:")).anyMatch(d -> d.startsWith("username:"))
                            .anyMatch(d -> d.startsWith("color:")).anyMatch(d -> d.startsWith("grayTone:"))
                            .anyMatch(d -> d.startsWith("refreshMinutes:"));
                });
        assertThatThrownBy(() -> create("{\"name\":\"x\",\"kind\":\"ics\",\"url\":\"https://u:p@h.example/a.ics\"}"))
                .isInstanceOf(ApiError.class).hasFieldOrPropertyWithValue("status", 400);
        assertThatThrownBy(() -> create("{\"name\":\"x\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\","
                + "\"ownerPersonId\":\"77\"}")).isInstanceOfSatisfying(ApiError.class,
                        e -> assertThat(e.details()).containsExactly("ownerPersonId: no such person"));
        Subscription webcal = create("{\"name\":\"Feiertage\",\"kind\":\"ics\",\"url\":\"webcal://h.example/f.ics\"}");
        assertThat(webcal.url().toString()).isEqualTo("https://h.example/f.ics");
        assertThat(webcal.owner().isShared()).isTrue();
        assertThat(webcal.refreshMinutes()).isEqualTo(SubscriptionInput.DEFAULT_REFRESH_MINUTES);
    }

    @Test
    void aStoredPasswordIsNotSentToAnotherServerWithoutTypingItAgain() {
        Subscription created = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://a.example/x.ics\","
                + "\"username\":\"u\",\"password\":\"geheim\"}");

        assertThatThrownBy(() -> subscriptions.update(created.id(), SubscriptionInput.merge(created,
                json("{\"url\":\"https://evil.example/x.ics\"}")))).isInstanceOf(ApiError.class)
                .hasMessageContaining("not valid");
        SubscriptionService.Updated samePlace = subscriptions.update(created.id(), SubscriptionInput.merge(created,
                json("{\"url\":\"https://A.example/other.ics\"}")));
        assertThat(samePlace.fetchChanged()).isTrue();
        assertThat(samePlace.subscription().fetchRevision()).isEqualTo(created.fetchRevision() + 1);
        assertThat(samePlace.subscription().password()).isEqualTo("geheim");
        SubscriptionService.Updated renamed = subscriptions.update(created.id(), SubscriptionInput.merge(
                samePlace.subscription(), json("{\"name\":\"B\",\"enabled\":false}")));
        assertThat(renamed.fetchChanged()).isFalse();
    }

    @Test
    void theStatusPageLearnsWhenASubscriptionIsFetchedNext() {
        clock.set(Instant.parse("2026-10-20T08:00:00Z"));
        Subscription sub = create("{\"name\":\"Chor\",\"kind\":\"ics\",\"url\":\"https://h.example/next.ics\"}");
        http.then(200, Map.of("Content-Type", List.of("text/calendar")), Fixtures.text("ics/weekly-dst-exdate.ics"));
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.UPDATED);
        assertThat(status.next()).as("after a success: the interval later")
                .containsEntry(sub.sourceId(), clock.instant().plus(Duration.ofMinutes(sub.refreshMinutes())));

        clock.set(clock.instant().plusSeconds(3600));
        http.then(503, Map.of(), "down");
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.FAILED);
        assertThat(status.next()).as("after the first failure: the first retry delay")
                .containsEntry(sub.sourceId(), clock.instant().plus(CalendarRefresher.FIRST_RETRY));

        refresher.forget(sub.id());
        assertThat(status.next()).doesNotContainKey(sub.sourceId());
    }

    @Test
    void icsWeeklySeriesWithExdatesAcrossTheDstChangeIsCachedAtLocalWallTime() {
        clock.set(Instant.parse("2026-10-20T08:00:00Z"));
        Subscription sub = create("{\"name\":\"Chor\",\"kind\":\"ics\",\"url\":\"https://h.example/chor.ics\"}");
        http.then(200, Map.of("Content-Type", List.of("text/calendar"), "ETag", List.of("\"v1\"")),
                Fixtures.text("ics/weekly-dst-exdate.ics"));

        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.UPDATED);

        List<CalendarEvent> chor = events(sub.id(), LocalDate.of(2026, 10, 13), LocalDate.of(2026, 12, 31)).stream()
                .filter(e -> e.title().equals("Chorprobe")).toList();
        assertThat(chor).extracting(e -> e.start().toLocalDate().toString()).contains("2026-10-22", "2026-11-05",
                "2026-11-19").doesNotContain("2026-10-29", "2026-11-12");
        assertThat(chor).allSatisfy(e -> assertThat(e.start().toLocalTime()).isEqualTo(LocalTime.of(18, 0)));
        assertThat(chor.getFirst().location()).isEqualTo("Gemeindehaus");
        FetchState state = store.state(sub.id());
        assertThat(state.etag()).isEqualTo("\"v1\"");
        assertThat(state.lastSuccess()).isEqualTo(clock.instant());
        assertThat(state.window().firstDay()).isEqualTo(LocalDate.of(2026, 10, 13));
        assertThat(state.eventCount()).isPositive();
        assertThat(status.last()).containsEntry(sub.sourceId(), "ok");

        // next refresh: conditional, 304, nothing re-parsed
        clock.set(clock.instant().plusSeconds(3600));
        http.then(304, Map.of(), "");
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.UNCHANGED);
        assertThat(http.requests().getLast().header("If-None-Match")).isEqualTo("\"v1\"");
        assertThat(store.state(sub.id()).lastSuccess()).isEqualTo(clock.instant());

        // a failure keeps the cached events and is visible in state and status
        clock.set(clock.instant().plusSeconds(3600));
        http.then(503, Map.of(), "down");
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.FAILED);
        FetchState failed = store.state(sub.id());
        assertThat(failed.failing()).isTrue();
        assertThat(failed.lastErrorCode()).isNotBlank();
        assertThat(failed.lastError()).doesNotContain("chor.ics");
        assertThat(status.last().get(sub.sourceId())).startsWith("failed:");
        assertThat(events(sub.id(), LocalDate.of(2026, 10, 13), LocalDate.of(2026, 12, 31))).hasSize(
                events(sub.id(), LocalDate.of(2026, 10, 13), LocalDate.of(2026, 12, 31)).size()).isNotEmpty();
    }

    /** M6c: PostgreSQL text columns refuse U+0000; a feed containing it must still be stored and shown. */
    @Test
    void aFeedWithANulCharacterIsStoredWithoutIt() {
        clock.set(Instant.parse("2026-12-01T09:00:00Z"));
        Subscription sub = create("{\"name\":\"Nul\",\"kind\":\"ics\",\"url\":\"https://h.example/nul.ics\"}");
        http.then(200, ICS, "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//t//t//EN\r\nBEGIN:VEVENT\r\n"
                + "UID:nul-1\r\nDTSTAMP:20261201T090000Z\r\nDTSTART:20261202T100000Z\r\nDTEND:20261202T110000Z\r\n"
                + "SUMMARY:Elternabend\0 Schule\r\nLOCATION:Aula\0\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n");

        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.UPDATED);

        assertThat(events(sub.id(), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3)))
                .extracting(CalendarEvent::title, CalendarEvent::location)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Elternabend Schule", "Aula"));
        assertThat(store.documents(sub.id())).singleElement().satisfies(d -> assertThat(d.ics()).doesNotContain("\0"));
    }

    @Test
    void anewDayReexpandsTheStoredDocumentsWithoutTheNetwork() {
        clock.set(Instant.parse("2026-10-20T08:00:00Z"));
        Subscription sub = create("{\"name\":\"Chor\",\"kind\":\"ics\",\"url\":\"https://h.example/chor.ics\"}");
        http.then(200, ICS, Fixtures.text("ics/weekly-dst-exdate.ics"));
        refresher.refreshNow(sub.id());

        clock.set(Instant.parse("2026-12-20T08:00:00Z"));
        assertThat(refresher.reexpand(sub.id(), java.time.Duration.ZERO)).isEqualTo(CalendarRefresher.Result.UNCHANGED);

        assertThat(http.requests()).hasSize(1);
        assertThat(store.state(sub.id()).window().firstDay()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(events(sub.id(), LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28))).extracting(CalendarEvent::title)
                .contains("Chorprobe");
    }

    @Test
    void allDayEventsKeepTheirDates() {
        Subscription sub = create("{\"name\":\"Feiertage\",\"kind\":\"ics\",\"url\":\"https://h.example/f.ics\"}");
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));

        refresher.refreshNow(sub.id());

        List<CalendarEvent> december = events(sub.id(), LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 10));
        assertThat(december).filteredOn(e -> e.title().equals("Heiligabend")).singleElement().satisfies(e -> {
            assertThat(e.allDay()).isTrue();
            assertThat(e.startDate()).isEqualTo(LocalDate.of(2026, 12, 24));
            assertThat(e.endDate()).isEqualTo(LocalDate.of(2026, 12, 25));
        });
        assertThat(december).filteredOn(e -> e.title().equals("Gelber Sack")).extracting(CalendarEvent::startDate)
                .doesNotContain(LocalDate.of(2026, 12, 30));
        // read in another zone: an all-day event stays on its date
        assertThat(store.events(List.of(sub.id()), Instant.parse("2026-12-24T00:00:00Z"),
                Instant.parse("2026-12-25T00:00:00Z"), ZoneId.of("America/New_York")))
                .filteredOn(e -> e.title().equals("Heiligabend")).singleElement()
                .satisfies(e -> assertThat(e.start().toLocalDate()).isEqualTo(LocalDate.of(2026, 12, 24)));
    }

    @Test
    void sogoMultistatusIsFetchedWithReportAndBasicAuth() {
        Subscription sub = create("{\"name\":\"Anna (SOGo)\",\"kind\":\"caldav\",\"url\":"
                + "\"https://mail.example.org/SOGo/dav/max.mustermann%40example.org/Calendar/personal/\","
                + "\"username\":\"max.mustermann@example.org\",\"password\":\"app-pw\",\"ownerPersonId\":\"1\"}");
        http.then(207, Map.of("Content-Type", List.of("application/xml; charset=utf-8")),
                Fixtures.text("sogo/calendar-query-personal.xml"));

        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.UPDATED);

        assertThat(http.requests().getFirst().method()).isEqualTo("REPORT");
        assertThat(http.requests().getFirst().header("Authorization")).startsWith("Basic ");
        List<CalendarEvent> events = events(sub.id(), LocalDate.of(2026, 11, 24), LocalDate.of(2027, 1, 31));
        assertThat(events).extracting(CalendarEvent::title).contains("Teammeeting", "Geburtstag Oma Müller",
                "Größe prüfen – Müßiggang vermeiden");
        assertThat(events).filteredOn(e -> e.title().equals("Teammeeting")).extracting(e -> e.start().toLocalDate())
                .contains(LocalDate.of(2026, 12, 7)).doesNotContain(LocalDate.of(2026, 12, 14));
        assertThat(store.documents(sub.id())).hasSizeGreaterThanOrEqualTo(3)
                .allSatisfy(document -> assertThat(document.source()).isNotEmpty());
        assertThat(store.state(sub.id()).problemCount()).isPositive();
    }

    @Test
    void aRefreshThatRacesAgainstAUrlChangeStoresNothing() {
        Subscription sub = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\"}");
        http.then(request -> {
            // the admin saves another URL while the old one is being fetched
            subscriptions.update(sub.id(), SubscriptionInput.merge(sub, json("{\"url\":\"https://h.example/b.ics\"}")));
            return new CalendarHttpResponse(200, request.uri(), ICS, Fixtures.text("ics/all-day.ics"));
        });

        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.SKIPPED);

        assertThat(store.state(sub.id()).hasData()).isFalse();
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM calendar_event WHERE subscription_id = ?",
                rows -> rows.getInt(1), sub.id())).contains(0);
    }

    @Test
    void deletingAPersonMakesTheirSubscriptionsSharedAndTheCalendarKeepsWorking() {
        Subscription anna = create("{\"name\":\"Anna\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\","
                + "\"ownerPersonId\":\"1\"}");
        Subscription ben = create("{\"name\":\"Ben\",\"kind\":\"ics\",\"url\":\"https://h.example/b.ics\","
                + "\"ownerPersonId\":\"2\"}");
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));
        refresher.refreshNow(anna.id());
        assertThat(hook.usage(1)).singleElement().satisfies(usage -> assertThat(usage.count()).isEqualTo(1));
        assertThat(hook.usage(2)).hasSize(1);

        tx.call(() -> {
            hook.onPersonDeleted(1, PersonDeletionPolicy.DELETE_ITEMS);
            return jdbc.update("DELETE FROM core_person WHERE id = 1");
        });

        assertThat(subscriptions.subscription(anna.id()).owner()).isEqualTo(PersonRef.SHARED);
        assertThat(subscriptions.subscription(ben.id()).owner()).isEqualTo(PersonRef.of(2));
        assertThat(hook.usage(1)).isEmpty();
        assertThat(events(anna.id(), LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 10))).isNotEmpty();
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));
        clock.set(clock.instant().plusSeconds(7200));
        assertThat(refresher.refreshNow(anna.id())).isEqualTo(CalendarRefresher.Result.UPDATED);
    }

    @Test
    void theHookRefusesToRunOutsideTheDeletingTransaction() {
        assertThatThrownBy(() -> hook.onPersonDeleted(1, PersonDeletionPolicy.MOVE_TO_SHARED))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void disablingASubscriptionRemovesItsStatusEntryIncludingAStaleError() {
        Subscription sub = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\"}");
        http.then(503, Map.of(), "down");
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.FAILED);
        assertThat(status.last().get(sub.sourceId())).startsWith("failed:");

        var response = resource.update(Long.toString(sub.id()),
                "{\"enabled\":false}".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(status.last()).as("a disabled calendar is never fetched again").doesNotContainKey(sub.sourceId());
    }

    @Test
    void deletingASubscriptionRemovesItsCache() {
        Subscription sub = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\"}");
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));
        refresher.refreshNow(sub.id());

        subscriptions.delete(sub.id());
        refresher.forget(sub.id());

        for (String table : List.of("calendar_event", "calendar_document", "calendar_fetch_state")) {
            assertThat(jdbc.queryOne("SELECT COUNT(*) FROM " + table, rows -> rows.getInt(1))).as(table).contains(0);
        }
        assertThat(status.last()).doesNotContainKey(sub.sourceId());
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.SKIPPED);
    }

    @Test
    void clearingDataAfterASourceChangeForgetsEventsAndValidators() {
        Subscription sub = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\"}");
        http.then(200, Map.of("Content-Type", List.of("text/calendar"), "ETag", List.of("\"x\"")),
                Fixtures.text("ics/all-day.ics"));
        refresher.refreshNow(sub.id());

        store.clearData(sub.id());

        assertThat(store.state(sub.id())).isEqualTo(FetchState.NONE);
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));
        refresher.refreshNow(sub.id());
        assertThat(http.requests().getLast().header("If-None-Match")).isNull();
    }

    @Test
    void connectionTestReportsSuccessAndFailureWithoutStoring() {
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));
        ConnectionTester.TestResult ok = tester.test(dev.inkboard.calendar.subscription.SubscriptionKind.ICS,
                java.net.URI.create("https://h.example/f.ics"), null);
        assertThat(ok.ok()).isTrue();
        assertThat(ok.eventCount()).isPositive();

        http.then(401, Map.of(), "no");
        ConnectionTester.TestResult denied = tester.test(dev.inkboard.calendar.subscription.SubscriptionKind.ICS,
                java.net.URI.create("https://h.example/f.ics"), null);
        assertThat(denied.ok()).isFalse();
        assertThat(denied.httpStatus()).isEqualTo(401);
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM calendar_event", rows -> rows.getInt(1))).contains(0);
    }

    @Test
    void theTickRefreshesDueSubscriptionsOnly() throws Exception {
        Subscription due = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\"}");
        create("{\"name\":\"B\",\"kind\":\"ics\",\"url\":\"https://h.example/b.ics\",\"enabled\":false}");
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));

        refresher.tick();
        assertThat(refresher.awaitIdle(Duration.ofSeconds(10))).isTrue();
        assertThat(http.requests()).hasSize(1);
        refresher.tick();
        assertThat(refresher.awaitIdle(Duration.ofSeconds(10))).isTrue();
        assertThat(http.requests()).as("interval not over").hasSize(1);
        assertThat(store.state(due.id()).hasData()).isTrue();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new AssertionError("latch not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void manualRefreshesAreCoalescedAndTheRequestThreadWaitsWithABound() throws Exception {
        Subscription sub = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\"}");
        CountDownLatch inFetch = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        http.then(request -> {
            inFetch.countDown();
            await(release);
            return new CalendarHttpResponse(200, request.uri(), ICS, Fixtures.text("ics/all-day.ics"));
        });
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            Future<CalendarRefresher.Result> first = pool.submit(() -> refresher.refreshNow(sub.id(),
                    Duration.ofSeconds(30)));
            assertThat(inFetch.await(10, TimeUnit.SECONDS)).isTrue();
            List<Future<CalendarRefresher.Result>> more = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                more.add(pool.submit(() -> refresher.refreshNow(sub.id(), Duration.ofMillis(300))));
            }
            for (Future<CalendarRefresher.Result> result : more) {
                // bounded: the request thread does not wait for the running fetch
                assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(CalendarRefresher.Result.BUSY);
            }
            release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(CalendarRefresher.Result.UPDATED);
            assertThat(refresher.awaitIdle(Duration.ofSeconds(10))).isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        // the running fetch plus one coalesced follow-up for the five requests, not six fetches
        assertThat(http.requests()).hasSize(2);
    }

    @Test
    void aBusyParseGateIsNeitherAFailureNorABackoff() throws Exception {
        Subscription sub = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\"}");
        http.then(200, ICS, Fixtures.text("ics/all-day.ics"));
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread other = new Thread(() -> gate.run(Duration.ofSeconds(5), () -> {
            holding.countDown();
            await(release);
            return null;
        }));
        other.start();
        try {
            assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
            refresher.refreshGateWait(Duration.ofMillis(100));
            assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.BUSY);
        } finally {
            refresher.refreshGateWait(ParseGate.REFRESH_WAIT);
            release.countDown();
            other.join(10_000);
        }
        FetchState state = store.state(sub.id());
        assertThat(state.consecutiveFailures()).isZero();
        assertThat(state.lastFailure()).isNull();
        assertThat(state.failing()).isFalse();
        assertThat(CalendarRefresher.due(state, 30, clock.instant())).as("tried again at the next tick").isTrue();
    }

    @Test
    void aStalledSourceDoesNotDelayTheOthersInTheTick() throws Exception {
        Subscription stalled = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/stall.ics\"}");
        Subscription healthy = create("{\"name\":\"B\",\"kind\":\"ics\",\"url\":\"https://h.example/b.ics\"}");
        CountDownLatch release = new CountDownLatch(1);
        java.util.function.Function<dev.inkboard.calendar.http.CalendarHttpRequest, CalendarHttpResponse> answer =
                request -> {
                    if (request.uri().getPath().contains("stall")) {
                        await(release);
                    }
                    return new CalendarHttpResponse(200, request.uri(), ICS, Fixtures.text("ics/all-day.ics"));
                };
        http.then(answer).then(answer);
        try {
            refresher.tick();
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!store.state(healthy.id()).hasData() && System.nanoTime() < end) {
                Thread.sleep(20);
            }
            assertThat(store.state(healthy.id()).hasData()).as("healthy source fetched while the other stalls")
                    .isTrue();
            assertThat(store.state(stalled.id()).hasData()).isFalse();
        } finally {
            release.countDown();
        }
        assertThat(refresher.awaitIdle(Duration.ofSeconds(10))).isTrue();
        assertThat(store.state(stalled.id()).hasData()).isTrue();
    }

    @Test
    void aFailureOfTheOldSourceIsNotRecordedForTheNewOne() {
        Subscription sub = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/old.ics\"}");
        http.then(request -> {
            subscriptions.update(sub.id(), SubscriptionInput.merge(sub, json("{\"url\":\"https://h.example/new.ics\"}")));
            store.clearData(sub.id());
            return new CalendarHttpResponse(500, request.uri(), Map.of(), "boom");
        });

        refresher.refreshNow(sub.id());

        FetchState state = store.state(sub.id());
        assertThat(state.lastFailure()).isNull();
        assertThat(state.consecutiveFailures()).isZero();
        assertThat(status.last()).as("no status entry for the old source's failure").doesNotContainKey(sub.sourceId());
    }

    // ---- person deletion racing an owner assignment ----
    // Acceptance tests of the PostgreSQL switch (M6c), plain foreign key, no application lock. (On H2 the FK
    // ON DELETE SET NULL alone let an uncommitted owner assignment and a concurrent deletion of that person both
    // commit, leaving an orphan.) PostgreSQL's FK check locks the parent row (FOR KEY SHARE), which serializes
    // the two; the FK violation of the losing assignment is answered with 400 unknown_person.

    /** What the core's PersonService.delete does: lock the person row, run the hook, delete the row. */
    private Void deletePerson(long id) {
        assertThat(jdbc.queryOne("SELECT id FROM core_person WHERE id = ? FOR UPDATE", rows -> rows.getLong(1), id))
                .isPresent();
        hook.onPersonDeleted(id, PersonDeletionPolicy.MOVE_TO_SHARED);
        jdbc.update("DELETE FROM core_person WHERE id = ?", id);
        return null;
    }

    private int orphans() {
        return jdbc.queryOne("SELECT COUNT(*) FROM calendar_subscription s WHERE s.owner_person_id IS NOT NULL "
                + "AND NOT EXISTS (SELECT 1 FROM core_person p WHERE p.id = s.owner_person_id)",
                rows -> rows.getInt(1)).orElseThrow();
    }

    private boolean isShared(long subscriptionId) {
        return jdbc.queryOne("SELECT COUNT(*) FROM calendar_subscription WHERE id = ? AND owner_person_id IS NULL",
                rows -> rows.getInt(1), subscriptionId).orElseThrow() == 1;
    }

    @Test
    void aDeletionWaitsForAnUncommittedAssignmentAndThenReleasesIt() throws Exception {
        CountDownLatch assigned = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Subscription> creating = pool.submit(() -> tx.call(() -> {
                Subscription created = create("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/a.ics\","
                        + "\"ownerPersonId\":\"1\"}");
                assigned.countDown();
                await(commit);
                return created;
            }));
            assertThat(assigned.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Void> deleting = pool.submit(() -> tx.call(() -> deletePerson(1)));
            Thread.sleep(300);
            assertThat(deleting.isDone()).as("the deletion waits for the uncommitted assignment").isFalse();
            commit.countDown();
            Subscription created = creating.get(10, TimeUnit.SECONDS);
            deleting.get(10, TimeUnit.SECONDS);

            assertThat(isShared(created.id())).as("the deletion hook saw the committed subscription").isTrue();
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(orphans()).isZero();
    }

    @Test
    void anAssignmentWaitsForAnUncommittedDeletionAndThenFailsCleanly() throws Exception {
        jdbc.update("INSERT INTO core_person (id, name) VALUES (3, 'Clara')");
        Subscription existing = create("{\"name\":\"B\",\"kind\":\"ics\",\"url\":\"https://h.example/b.ics\"}");
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Void> deleting = pool.submit(() -> tx.call(() -> {
                deletePerson(1);
                deletePerson(2);
                deleted.countDown();
                await(commit);
                return null;
            }));
            assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Subscription> creating = pool.submit(() -> create("{\"name\":\"A\",\"kind\":\"ics\","
                    + "\"url\":\"https://h.example/a.ics\",\"ownerPersonId\":\"2\"}"));
            Future<?> updating = pool.submit(() -> subscriptions.update(existing.id(),
                    SubscriptionInput.merge(existing, json("{\"ownerPersonId\":\"1\"}"))));
            Thread.sleep(300);
            assertThat(creating.isDone()).as("the assignment waits for the uncommitted deletion").isFalse();
            commit.countDown();
            deleting.get(10, TimeUnit.SECONDS);

            for (Future<?> assignment : List.of(creating, updating)) {
                assertThatThrownBy(() -> assignment.get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                        .cause().isInstanceOfSatisfying(ApiError.class, e -> {
                            assertThat(e.status()).isEqualTo(400);
                            assertThat(e.code()).isEqualTo("unknown_person");
                        });
            }
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM calendar_subscription", rows -> rows.getInt(1))).contains(1);
        assertThat(isShared(existing.id())).isTrue();
        assertThat(orphans()).isZero();
    }
}
