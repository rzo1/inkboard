package dev.inkboard.core.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The admin sessions, kept in memory: a restart of the server logs everybody out.
 *
 * <p>A session is identified by a random 256 bit token that only the browser knows (cookie); the
 * registry keeps its SHA-256, so a memory dump or a log of the map never yields usable tokens.
 * Sessions end after {@link #IDLE_TIMEOUT} without a request and after {@link #MAX_AGE} at the latest.
 */
public final class SessionRegistry {

    public static final Duration IDLE_TIMEOUT = Duration.ofDays(30);
    public static final Duration MAX_AGE = Duration.ofDays(90);
    static final int MAX_SESSIONS = 50;

    /**
     * @param token     value of the session cookie; only present in the result of {@link #create()}
     * @param csrfToken value the client must send in the CSRF header of mutating requests
     */
    public record Session(String key, String token, String csrfToken, long createdMs) {
        /** Never prints the session or CSRF token (nor the key derived from the token). */
        @Override
        public String toString() {
            return "Session[key=***, token=***, csrfToken=***, createdMs=" + createdMs + "]";
        }
    }

    private static final class Entry {
        final Session session;
        volatile long lastUsedMs;

        Entry(Session session, long now) {
            this.session = session;
            this.lastUsedMs = now;
        }
    }

    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Entry> sessions = new ConcurrentHashMap<>();

    public SessionRegistry(Clock clock) {
        this.clock = clock;
    }

    public Session create() {
        long now = clock.millis();
        purge(now);
        while (sessions.size() >= MAX_SESSIONS) {
            sessions.entrySet().stream()
                    .min(Comparator.comparingLong(entry -> entry.getValue().lastUsedMs))
                    .ifPresent(oldest -> sessions.remove(oldest.getKey()));
        }
        String token = randomToken();
        Session session = new Session(key(token), token, randomToken(), now);
        sessions.put(session.key(), new Entry(new Session(session.key(), null, session.csrfToken(), now), now));
        return session;
    }

    /** The live session of a cookie value; refreshes its idle timer. */
    public Optional<Session> find(String token) {
        if (token == null || token.isEmpty() || token.length() > 200) {
            return Optional.empty();
        }
        long now = clock.millis();
        Entry entry = sessions.get(key(token));
        if (entry == null) {
            return Optional.empty();
        }
        if (expired(entry, now)) {
            sessions.remove(entry.session.key());
            return Optional.empty();
        }
        entry.lastUsedMs = now;
        return Optional.of(entry.session);
    }

    public void invalidate(Session session) {
        if (session != null) {
            sessions.remove(session.key());
        }
    }

    /** Ends every session except the given one (after a password change). */
    public void invalidateAllExcept(Session keep) {
        sessions.keySet().removeIf(key -> keep == null || !key.equals(keep.key()));
    }

    public int size() {
        purge(clock.millis());
        return sessions.size();
    }

    private void purge(long now) {
        sessions.values().removeIf(entry -> expired(entry, now));
    }

    private static boolean expired(Entry entry, long now) {
        return now - entry.lastUsedMs >= IDLE_TIMEOUT.toMillis()
                || now - entry.session.createdMs() >= MAX_AGE.toMillis();
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String key(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
