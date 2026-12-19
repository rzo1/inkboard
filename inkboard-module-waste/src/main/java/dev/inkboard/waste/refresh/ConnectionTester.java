package dev.inkboard.waste.refresh;

import dev.inkboard.waste.config.WasteRules;
import dev.inkboard.waste.http.Credentials;
import dev.inkboard.waste.http.IcsFetcher;
import dev.inkboard.waste.http.WasteFetchException;
import dev.inkboard.waste.http.WasteHttp;
import dev.inkboard.waste.ical.IcsParseException;
import dev.inkboard.waste.ical.ParsedFeed;
import dev.inkboard.waste.ical.Pickup;
import dev.inkboard.waste.ical.PickupExpander;
import dev.inkboard.waste.type.WasteClassifier;
import dev.inkboard.waste.type.WasteType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * "Test connection" of the web UI: fetches a feed once through the same guarded HTTP stack as the refresh, expands
 * it and classifies the next pickups with the current rules, without storing anything.
 */
@ApplicationScoped
public class ConnectionTester {

    /** Next pickups returned as a sample. */
    public static final int SAMPLE_SIZE = 8;
    static final Duration GATE_WAIT = Duration.ofSeconds(10);

    private static final Logger LOG = LogManager.getLogger(ConnectionTester.class);

    /** A pickup of the sample with the types the rules give it. */
    public record SamplePickup(LocalDate date, String summary, Set<WasteType> types) {
    }

    /**
     * @param ok          the source answered with an iCalendar file
     * @param code        {@code OK}, a {@code FetchFailure} name, {@code BUSY} or {@code INTERNAL}
     * @param message     English detail without secrets, or {@code null}
     * @param httpStatus  status of the failing response, or {@code -1}
     * @param pickupCount pickups in the cache window
     * @param next        the next pickups from today
     */
    public record TestResult(boolean ok, String code, String message, int httpStatus, int eventCount,
            int pickupCount, int problemCount, List<String> problems, List<SamplePickup> next) {

        public TestResult {
            problems = List.copyOf(problems);
            next = List.copyOf(next);
        }

        static TestResult failed(String code, String message, int httpStatus) {
            return new TestResult(false, code, message, httpStatus, 0, 0, 0, List.of(), List.of());
        }
    }

    @Inject
    private WasteHttp http;

    @Inject
    private ParseGate gate;

    @Inject
    private WasteSettings settings;

    @Inject
    private WasteRules rules;

    @Inject
    private Clock clock;

    public TestResult test(URI url, Credentials credentials) {
        ZoneId zone = settings.zone();
        WasteSettings.Window window = WasteSettings.window(clock.instant(), zone);
        LocalDate today = clock.instant().atZone(zone).toLocalDate();
        try {
            IcsFetcher.Result result = new IcsFetcher(http).fetch(url, credentials, null, null);
            if (!(result instanceof IcsFetcher.Modified modified)) {
                return new TestResult(true, "OK", null, -1, 0, 0, 0, List.of(), List.of());
            }
            ParsedFeed feed = gate.run(GATE_WAIT, () -> {
                try {
                    return PickupExpander.parse(modified.text(), window.from(), window.to(), zone);
                } catch (IcsParseException e) {
                    return null;
                }
            });
            if (feed == null) {
                return TestResult.failed("INVALID_RESPONSE", "Not a usable iCalendar file", -1);
            }
            WasteClassifier classifier = new WasteClassifier(rules.rules());
            List<SamplePickup> next = feed.pickups().stream().filter(pickup -> !pickup.date().isBefore(today))
                    .limit(SAMPLE_SIZE).map(pickup -> sample(pickup, classifier)).toList();
            return new TestResult(true, "OK", null, -1, feed.eventCount(), feed.pickups().size(),
                    feed.problems().size(), feed.problems().stream().limit(5).toList(), next);
        } catch (WasteFetchException e) {
            return TestResult.failed(e.failure().name(), e.getMessage(), e.status());
        } catch (ParseGate.BusyException e) {
            return TestResult.failed("BUSY", e.getMessage(), -1);
        } catch (RuntimeException e) {
            LOG.error("Waste calendar connection test failed unexpectedly", e);
            return TestResult.failed("INTERNAL", "Unexpected error (" + e.getClass().getSimpleName() + ")", -1);
        }
    }

    private static SamplePickup sample(Pickup pickup, WasteClassifier classifier) {
        return new SamplePickup(pickup.date(), pickup.summary(), classifier.types(pickup.summary()));
    }
}
