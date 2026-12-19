package dev.inkboard.calendar.refresh;

import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarHttp;
import dev.inkboard.calendar.http.Credentials;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.subscription.SubscriptionKind;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * "Test connection" of the web UI: fetches a source once with the given settings (through the same
 * guarded HTTP stack as the refresh) and expands it, without storing anything.
 */
@ApplicationScoped
public class ConnectionTester {

    private static final Logger LOG = LogManager.getLogger(ConnectionTester.class);

    /**
     * @param ok          the source answered with calendar data
     * @param code        {@code OK}, a {@code CalendarFetchException.Failure} name, {@code BUSY} or {@code INTERNAL}
     * @param message     English detail without secrets, or {@code null}
     * @param httpStatus  status of the failing response, or {@code -1}
     * @param eventCount  events in the cache window
     * @param problems    the first feed problems
     */
    public record TestResult(boolean ok, String code, String message, int httpStatus, int eventCount,
            int problemCount, List<String> problems) {

        public TestResult {
            problems = List.copyOf(problems);
        }
    }

    @Inject
    private CalendarHttp http;

    @Inject
    private ParseGate gate;

    @Inject
    private CalendarSettings settings;

    @Inject
    private Clock clock;

    public TestResult test(SubscriptionKind kind, URI url, Credentials credentials) {
        ExpansionWindow window = settings.window(clock.instant());
        try {
            CalendarFetcher.Outcome outcome = new CalendarFetcher(http, clock).fetch(kind, url, credentials, window,
                    null, null);
            if (!(outcome instanceof CalendarFetcher.Fetched fetched)) {
                return new TestResult(true, "OK", null, -1, 0, 0, List.of());
            }
            CalendarSnapshot snapshot = gate.run(ParseGate.TEST_WAIT, () -> CalendarFetcher.expand("test",
                    fetched.documents(), fetched.etag(), fetched.fetchedAt(), window, fetched.skipped()));
            return new TestResult(true, "OK", null, -1, snapshot.events().size(), snapshot.problems().size(),
                    snapshot.problems().stream().limit(5).map(problem -> problem.message()).toList());
        } catch (CalendarFetchException e) {
            return new TestResult(false, e.failure().name(), e.getMessage(), e.status(), 0, 0, List.of());
        } catch (ParseGate.BusyException e) {
            return new TestResult(false, "BUSY", e.getMessage(), -1, 0, 0, List.of());
        } catch (RuntimeException e) {
            LOG.error("Calendar connection test failed unexpectedly", e);
            return new TestResult(false, "INTERNAL", "Unexpected error (" + e.getClass().getSimpleName() + ")", -1, 0,
                    0, List.of());
        }
    }
}
