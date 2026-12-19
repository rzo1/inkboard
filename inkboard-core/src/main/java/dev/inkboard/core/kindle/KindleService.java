package dev.inkboard.core.kindle;

import dev.inkboard.core.auth.PasswordHasher;
import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.util.Causes;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * What happens when a device fetches its image: token check, recording of the visit (last seen,
 * battery), moving the playlist cursor, rendering.
 */
@ApplicationScoped
public class KindleService {

    /**
     * @param png            the image
     * @param refreshSeconds the target's refresh hint ({@code X-Inkboard-Refresh})
     * @param schedule       the refresh schedule ({@code X-Inkboard-Schedule})
     * @param timezone       the target's time zone, in which the device evaluates the schedule
     * @param posixTimeZone  its POSIX TZ rule ({@code X-Inkboard-Tz-Posix}; the device has no zoneinfo)
     */
    public record Image(byte[] png, int refreshSeconds, CronSchedule schedule, String timezone,
            String posixTimeZone) {
    }

    @Inject
    private TargetService targets;

    @Inject
    private SecretCipher cipher;

    @Inject
    private RenderService render;

    @Inject
    private ScheduleGenerator schedules;

    @Inject
    private Clock clock;

    private static final Logger LOG = LogManager.getLogger(KindleService.class);

    private final SecureRandom random = new SecureRandom();
    /** Targets whose unreadable token was already logged (once each, not on every device request). */
    private final java.util.Set<String> unreadableWarned = ConcurrentHashMap.newKeySet();
    /** One lock per target: two simultaneous fetches of a device must not move the cursor twice from the same state. */
    private final ConcurrentMap<String, Object> locks = new ConcurrentHashMap<>();
    /** Compared against when the target does not exist, so both cases do the same work. */
    private String dummyTokenEncrypted;

    @PostConstruct
    void init() {
        dummyTokenEncrypted = cipher.encrypt(newToken());
    }

    /** A new random access token (256 bit, URL-safe). */
    public String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * The access token of a target in clear text (admin API).
     *
     * @return empty if the stored token cannot be decrypted with this installation's key (a database restored
     *         without its {@code secret.key}); the admin has to regenerate it
     */
    public Optional<String> token(TargetEntity target) {
        return readable(target.getId(), target.getAccessTokenEncrypted());
    }

    /** Decrypts a stored token; an unreadable one is "no valid token" (logged once per target at WARN). */
    private Optional<String> readable(String targetId, String encrypted) {
        try {
            String token = cipher.decrypt(encrypted);
            unreadableWarned.remove(targetId);
            return Optional.of(token);
        } catch (SecretCipher.SecretException e) {
            if (unreadableWarned.add(targetId)) {
                LOG.warn("The access token of target {} cannot be decrypted with the key of this installation "
                        + "(database restored without its secret.key?): every device request is refused until "
                        + "the token is regenerated in the web app", targetId);
            }
            return Optional.empty();
        }
    }

    /**
     * @param token     value of the {@code token} parameter, may be {@code null}
     * @param telemetry what the device reported, already validated
     * @param action    value of the {@code action} parameter, may be anything
     * @return the image, or empty if the target does not exist or the token is wrong; the caller
     *         must answer both cases identically
     */
    public Optional<Image> fetch(String targetId, String token, Telemetry telemetry, String action) {
        Optional<TargetEntity> target = targets.findTarget(targetId);
        String expected = target.isPresent()
                ? readable(target.get().getId(), target.get().getAccessTokenEncrypted()).orElse(null)
                : cipher.decrypt(dummyTokenEncrypted);
        // always compared, in constant time; only then the existence of the target decides
        boolean matches = PasswordHasher.constantTimeEquals(expected, token);
        if (!matches || target.isEmpty()) {
            return Optional.empty();
        }
        // one instant for the whole request: playlist windows, last seen, every part of the image
        Instant now = clock.instant();
        TargetService.Visit visit;
        synchronized (locks.computeIfAbsent(target.get().getId(), id -> new Object())) {
            try {
                visit = targets.recordVisit(target.get().getId(), telemetry, Playlist.Action.parse(action), now);
            } catch (RuntimeException e) {
                // deleted between the token check and now (possibly wrapped by the transaction interceptor): the
                // same answer as an unknown target; anything else (lock timeout, deadlock) goes to the mapper
                if (Causes.find(e, ApiError.class).filter(api -> api.status() == 404).isPresent()) {
                    locks.remove(target.get().getId());
                    return Optional.empty();
                }
                throw e;
            }
        }
        // the same context as the preview of the admin API: identical images for the same clock
        // the same context as the admin preview, marked as the device's fetch (per-fetch widget state)
        RenderContext ctx = render.deviceContext(visit.target(), Clock.fixed(now, ZoneOffset.UTC));
        FooterSettings footer = TargetData.of(visit.target()).footer();
        byte[] png = visit.page() == null ? render.noPagesPng(ctx, footer)
                : render.pagePng(visit.widgets(), ctx, footer);
        TargetEntity rendered = visit.target();
        java.time.ZoneId zone = TargetData.zoneOrDefault(rendered.getTimezone());
        return Optional.of(new Image(png, schedules.refreshSeconds(rendered, now), schedules.schedule(rendered, now),
                zone.getId(),
                PosixTimeZone.of(zone, now)));
    }
}
