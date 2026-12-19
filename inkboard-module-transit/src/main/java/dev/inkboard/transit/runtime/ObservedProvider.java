package dev.inkboard.transit.runtime;

import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.TransitProviderException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Wraps a provider and records the outcome of every departure request for the status page (last fetch, last error,
 * number of requests). Unexpected exceptions (anything but {@link TransitProviderException}) are logged here with
 * their full stack trace, server-side only: the cache passes on only their class name, so no internals reach the
 * clients. Expected provider failures are logged in one line.
 */
public final class ObservedProvider implements DepartureProvider {

    private static final Logger LOG = LogManager.getLogger(ObservedProvider.class);

    /** What the status page shows per provider. */
    public record Status(Instant lastAttempt, Instant lastSuccess, Instant lastFailure, String lastError,
            String lastErrorKind, long requests) {

        static final Status NONE = new Status(null, null, null, null, null, 0);

        public boolean failing() {
            return lastFailure != null && (lastSuccess == null || lastFailure.isAfter(lastSuccess));
        }
    }

    /** Receives every outcome (the runtime forwards it to the core's data source status). */
    public interface Listener {
        void success(String providerId, Instant at);

        void failure(String providerId, Instant at, String message);
    }

    private final DepartureProvider delegate;
    private final Clock clock;
    private final Listener listener;
    private final AtomicReference<Status> status = new AtomicReference<>(Status.NONE);
    private final AtomicLong requests = new AtomicLong();

    public ObservedProvider(DepartureProvider delegate, Clock clock, Listener listener) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    public Status status() {
        return status.get();
    }

    public DepartureProvider delegate() {
        return delegate;
    }

    @Override
    public String id() {
        return delegate.id();
    }

    @Override
    public Attribution attribution() {
        return delegate.attribution();
    }

    @Override
    public boolean supportsStopSearch() {
        return delegate.supportsStopSearch();
    }

    @Override
    public List<Stop> searchStops(String query) {
        try {
            return delegate.searchStops(query);
        } catch (TransitProviderException e) {
            LOG.info("Stop search at provider {} failed: {}", id(), e.toString());
            throw e;
        } catch (RuntimeException e) {
            LOG.error("Stop search at provider {} failed unexpectedly", id(), e);
            throw new TransitProviderException(TransitProviderException.Kind.PROVIDER_ERROR,
                    "unexpected error in provider " + id() + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    @Override
    public List<Departure> departures(String stopId, Instant from, int limit, DepartureFilter filters) {
        Instant at = clock.instant();
        long count = requests.incrementAndGet();
        try {
            List<Departure> result = delegate.departures(stopId, from, limit, filters);
            status.updateAndGet(s -> new Status(at, at, s.lastFailure(), s.lastError(), s.lastErrorKind(), count));
            listener.success(id(), at);
            return result;
        } catch (TransitProviderException e) {
            if (e.getCause() != null) {
                // full stack trace server-side only; clients get the exception's short message
                LOG.warn("Departures of {} at provider {} failed: {}", stopId, id(), e.getMessage(), e);
            } else {
                LOG.info("Departures of {} at provider {} failed: {}", stopId, id(), e.toString());
            }
            fail(at, count, e.getMessage(), e.kind().name());
            throw e;
        } catch (RuntimeException | Error e) {
            if (e instanceof VirtualMachineError) {
                throw e;
            }
            LOG.error("Departures of {} at provider {} failed unexpectedly", stopId, id(), e);
            fail(at, count, "unexpected error (" + e.getClass().getSimpleName() + ")", "INTERNAL");
            throw e;
        }
    }

    private void fail(Instant at, long count, String message, String kind) {
        status.updateAndGet(s -> new Status(at, s.lastSuccess(), at, message, kind, count));
        listener.failure(id(), at, message);
    }
}
