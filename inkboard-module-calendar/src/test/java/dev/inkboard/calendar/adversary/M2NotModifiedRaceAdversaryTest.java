package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import dev.inkboard.testsupport.TestPostgres;

import dev.inkboard.calendar.CalendarModule;
import dev.inkboard.calendar.cache.CalendarStore;
import dev.inkboard.calendar.cache.FetchState;
import dev.inkboard.calendar.http.CalendarHttpResponse;
import dev.inkboard.calendar.refresh.CalendarRefresher;
import dev.inkboard.calendar.refresh.CalendarSettings;
import dev.inkboard.calendar.refresh.ConnectionTester;
import dev.inkboard.calendar.refresh.ParseGate;
import dev.inkboard.calendar.subscription.CalendarPersonHook;
import dev.inkboard.calendar.subscription.Subscription;
import dev.inkboard.calendar.subscription.SubscriptionInput;
import dev.inkboard.calendar.subscription.SubscriptionService;
import dev.inkboard.calendar.testsupport.ComponentDoubles;
import dev.inkboard.calendar.testsupport.Fixtures;
import dev.inkboard.spi.db.Jdbc;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.time.Instant;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Adversary M2 round 1 (MINOR, opt-in with {@code -Dinkboard.adversary.minor=true}).
 *
 * <p>The revision guard covers {@code storeFetched} and {@code storeExpanded}, but not
 * {@code CalendarStore.recordUnchanged}: a conditional GET of the <b>old</b> URL that answers 304
 * while the admin saves a new URL (the resource then clears the cache) re-creates the fetch state of
 * the new source with the old source's ETag, a last success and a last attempt of "now". The new
 * source has never been fetched, yet the subscription page and the status page report success, and
 * {@code due()} is false for the whole refresh interval, so the scheduler does not fetch the new URL
 * (only the resource's {@code refreshSoon} can, if it gets the lock within 45 s).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class M2NotModifiedRaceAdversaryTest {

    private static final Map<String, List<String>> ICS_V1 = Map.of("Content-Type", List.of("text/calendar"),
            "ETag", List.of("\"old-v1\""));

    @Module
    @Classes(cdi = true, value = {
            CalendarModule.class, SubscriptionService.class, CalendarStore.class, CalendarRefresher.class,
            ConnectionTester.class, ParseGate.class, CalendarSettings.class, CalendarPersonHook.class,
            ComponentDoubles.Infrastructure.class, ComponentDoubles.TestClock.class, ComponentDoubles.FakeCipher.class,
            ComponentDoubles.MemorySettings.class, ComponentDoubles.RecordingStatus.class,
            ComponentDoubles.Persons.class, ComponentDoubles.ScriptedHttp.class, ComponentDoubles.Tx.class})
    public WebApp app() {
        return new WebApp().contextRoot("calendar-adv");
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
    private SubscriptionService subscriptions;
    @Inject
    private CalendarStore store;
    @Inject
    private CalendarRefresher refresher;

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    @Test
    void a304OfTheOldSourceDoesNotMarkTheNewSourceAsFetched() {
        infrastructure.migrate();
        http.reset();
        jdbc.update("DELETE FROM calendar_subscription");
        clock.set(Instant.parse("2026-12-01T09:00:00Z"));
        Subscription sub = subscriptions.create(SubscriptionInput.merge(null,
                json("{\"name\":\"A\",\"kind\":\"ics\",\"url\":\"https://h.example/old.ics\"}")));
        http.then(200, ICS_V1, Fixtures.text("ics/all-day.ics"));
        assertThat(refresher.refreshNow(sub.id())).isEqualTo(CalendarRefresher.Result.UPDATED);

        clock.set(clock.instant().plusSeconds(3600));
        http.then(request -> {
            // while the conditional GET of the old URL runs, the admin saves a new URL (what
            // CalendarResource.update does: update, then clear the cache of the old source)
            subscriptions.update(sub.id(), SubscriptionInput.merge(sub,
                    json("{\"url\":\"https://h.example/new.ics\"}")));
            store.clearData(sub.id());
            return new CalendarHttpResponse(304, request.uri(), Map.of(), "");
        });
        refresher.refreshNow(sub.id());

        FetchState state = store.state(sub.id());
        assertThat(state.etag()).as("validator of the old source on the new one").isNotEqualTo("\"old-v1\"");
        assertThat(state.lastSuccess()).as("the new source was never fetched").isNull();
        assertThat(state.lastAttempt()).as("no attempt of the new source yet (else the tick waits a whole interval)")
                .isNull();
    }
}
