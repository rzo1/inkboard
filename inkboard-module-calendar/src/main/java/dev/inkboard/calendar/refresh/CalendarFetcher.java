package dev.inkboard.calendar.refresh;

import dev.inkboard.calendar.caldav.CalDavClient;
import dev.inkboard.calendar.caldav.CalDavResult;
import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarHttp;
import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.ics.IcsClient;
import dev.inkboard.calendar.ics.IcsFetchResult;
import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.FeedProblem;
import dev.inkboard.calendar.model.PayloadDocument;
import dev.inkboard.calendar.subscription.SubscriptionKind;
import dev.inkboard.calendar.http.Credentials;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One network fetch of a subscription (CalDAV {@code REPORT} for the cache window, or a conditional
 * ICS GET) and the expansion of documents into a snapshot. No database, no locks: the caller decides
 * what to store and holds the {@link ParseGate} around {@link #expand}.
 */
public final class CalendarFetcher {

    /** What a fetch returned. */
    public sealed interface Outcome permits Fetched, NotModified {
    }

    /**
     * New data.
     *
     * @param skipped CalDAV responses without usable data (reported as problems)
     */
    public record Fetched(List<PayloadDocument> documents, String etag, String lastModified, Instant fetchedAt,
            List<FeedProblem> skipped) implements Outcome {

        public Fetched {
            documents = List.copyOf(documents);
            skipped = List.copyOf(skipped);
        }

        @Override
        public String toString() {
            return "Fetched[documents=" + documents.size() + ", fetchedAt=" + fetchedAt + "]";
        }
    }

    /** HTTP 304: the stored documents are still current. */
    public record NotModified(String etag, String lastModified, Instant at) implements Outcome {
    }

    private final CalendarHttp http;
    private final Clock clock;

    public CalendarFetcher(CalendarHttp http, Clock clock) {
        this.http = Objects.requireNonNull(http, "http");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @param etag         validator of the stored ICS document, or {@code null} for an unconditional GET
     * @param lastModified validator of the stored ICS document, or {@code null}
     * @throws CalendarFetchException on every failure (blocked URL, HTTP status, timeout, no calendar)
     */
    public Outcome fetch(SubscriptionKind kind, URI url, Credentials credentials, ExpansionWindow window, String etag,
            String lastModified) {
        if (kind == SubscriptionKind.CALDAV) {
            CalDavResult result = new CalDavClient(http, clock).query(url, credentials, window.from(), window.to());
            CalendarPayload payload = result.toPayload("caldav");
            return new Fetched(payload.documents(), "", "", result.fetchedAt(), result.skipped());
        }
        IcsFetchResult result = new IcsClient(http, clock).fetch(url, credentials, etag, lastModified);
        if (result instanceof IcsFetchResult.Modified modified) {
            return new Fetched(List.of(new PayloadDocument("", modified.etag(), modified.body())), modified.etag(),
                    modified.lastModified(), modified.fetchedAt(), List.of());
        }
        IcsFetchResult.NotModified unchanged = (IcsFetchResult.NotModified) result;
        return new NotModified(unchanged.etag(), unchanged.lastModified(), unchanged.fetchedAt());
    }

    /**
     * Expands documents into the events of {@code window}. CPU and memory heavy for large feeds: call
     * it inside the {@link ParseGate}.
     *
     * @param extraProblems problems found while fetching (CalDAV responses without data), listed first
     */
    public static CalendarSnapshot expand(String calendarId, List<PayloadDocument> documents, String etag,
            Instant fetchedAt, ExpansionWindow window, List<FeedProblem> extraProblems) {
        CalendarSnapshot snapshot = CalendarExpander.expand(new CalendarPayload(calendarId, documents, etag, fetchedAt),
                window);
        if (extraProblems.isEmpty()) {
            return snapshot;
        }
        List<FeedProblem> problems = new ArrayList<>(extraProblems);
        problems.addAll(snapshot.problems());
        return new CalendarSnapshot(snapshot.calendarId(), snapshot.etag(), snapshot.fetchedAt(), snapshot.window(),
                snapshot.events(), problems);
    }
}
