package dev.inkboard.transit.cache;

import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Stop search in front of a provider: identical queries (case- and blank-insensitive) within the TTL are answered
 * from memory, other queries go through a token bucket per provider that is separate from the departure buckets
 * (typing in the UI must not use up the departure budget). Identical concurrent queries share one request
 * (single flight; the others wait for it, bounded). Errors are not cached. Stop search is an explicit UI action,
 * not a render path, so it may wait for the network.
 *
 * <p>The M5 UI must still debounce its autocomplete (send a query only after about 400 ms without typing and
 * from 3 characters on); this class is the safety net, not the UX.
 */
public final class StopSearchCache {

    public static final Duration DEFAULT_TTL = Duration.ofMinutes(10);
    public static final int DEFAULT_MAX_ENTRIES = 200;

    private record Key(String providerId, String query) {
    }

    private record Entry(List<Stop> stops, Instant at) {
    }

    private final Clock clock;
    private final Duration ttl;
    private final RateLimiters rateLimiters;
    private final int maxEntries;
    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();
    private final Map<Key, CompletableFuture<List<Stop>>> inFlight = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> generations = new ConcurrentHashMap<>();
    /** Identical concurrent searches wait for the running one at most this long (HTTP deadline + margin). */
    private final Duration waitTimeout = DepartureCache.DEFAULT_WAIT_TIMEOUT;

    public StopSearchCache(Clock clock, Duration ttl, RateLimiters rateLimiters, int maxEntries) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ttl = Objects.requireNonNull(ttl, "ttl");
        this.rateLimiters = Objects.requireNonNull(rateLimiters, "rateLimiters");
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be at least 1");
        }
        this.maxEntries = maxEntries;
    }

    /** 10 min TTL; burst of 10 searches, then 20 per minute per provider. */
    public static StopSearchCache withDefaults(Clock clock) {
        return new StopSearchCache(clock, DEFAULT_TTL, new RateLimiters(clock, 10, 20, Duration.ofMinutes(1)),
                DEFAULT_MAX_ENTRIES);
    }

    /**
     * @throws TransitProviderException from the provider, or {@code RATE_LIMITED} without a request
     */
    public List<Stop> search(DepartureProvider provider, String query) {
        String normalized = query == null ? "" : query.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return List.of();
        }
        Key key = new Key(provider.id(), normalized);
        long generation = generation(provider.id());
        Instant now = clock.instant();
        Entry e = entries.get(key);
        if (e != null && !now.isBefore(e.at()) && now.isBefore(e.at().plus(ttl))) {
            return e.stops();
        }
        CompletableFuture<List<Stop>> mine = new CompletableFuture<>();
        CompletableFuture<List<Stop>> running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            return join(running);
        }
        try {
            Entry fresh = entries.get(key);
            List<Stop> stops;
            if (fresh != null && !now.isBefore(fresh.at()) && now.isBefore(fresh.at().plus(ttl))) {
                stops = fresh.stops(); // finished between the check and putIfAbsent
            } else {
                if (!rateLimiters.tryAcquire(provider.id())) {
                    throw new TransitProviderException(Kind.RATE_LIMITED,
                            "too many stop searches for provider " + provider.id() + "; please wait a moment");
                }
                stops = List.copyOf(provider.searchStops(query));
                if (generation == generation(provider.id())) { // not invalidated meanwhile
                    entries.put(key, new Entry(stops, now));
                }
                while (entries.size() > maxEntries) {
                    entries.entrySet().stream().min(Comparator.comparing(en -> en.getValue().at()))
                            .ifPresent(oldest -> entries.remove(oldest.getKey(), oldest.getValue()));
                }
            }
            mine.complete(stops);
            return stops;
        } catch (RuntimeException | Error failure) {
            mine.completeExceptionally(failure);
            throw failure;
        } finally {
            inFlight.remove(key, mine);
        }
    }

    /** Waits for an identical search in progress (bounded); its failure is this caller's failure. */
    private List<Stop> join(CompletableFuture<List<Stop>> running) {
        try {
            return running.get(waitTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw new TransitProviderException(Kind.NETWORK, "stop search still running, please try again");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransitProviderException(Kind.NETWORK, "interrupted while waiting for stop search");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof TransitProviderException tpe) {
                throw tpe;
            }
            if (e.getCause() instanceof Error err) {
                throw err;
            }
            throw new TransitProviderException(Kind.PROVIDER_ERROR,
                    "stop search failed (" + e.getCause().getClass().getSimpleName() + ")");
        }
    }

    /**
     * Forgets every cached answer of a provider (its base URL, key or kind changed, or it was deleted). A search of
     * the old configuration that is still running stores nothing.
     */
    public void invalidate(String providerId) {
        generations.computeIfAbsent(providerId, id -> new AtomicLong()).incrementAndGet();
        entries.keySet().removeIf(key -> key.providerId().equals(providerId));
    }

    private long generation(String providerId) {
        AtomicLong g = generations.get(providerId);
        return g == null ? 0 : g.get();
    }

    public int size() {
        return entries.size();
    }
}
