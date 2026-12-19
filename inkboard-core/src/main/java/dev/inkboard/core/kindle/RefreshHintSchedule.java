package dev.inkboard.core.kindle;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.target.PageEntity;
import dev.inkboard.core.target.PlaylistStore;
import dev.inkboard.core.target.QuietHours;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.WidgetEntity;
import dev.inkboard.spi.schedule.PlacedWidget;
import dev.inkboard.spi.schedule.RefreshWindow;
import dev.inkboard.spi.schedule.RefreshWindowSource;
import dev.inkboard.spi.schedule.TargetLayouts;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.io.StringReader;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The refresh schedule of a target: one baseline expression from the refresh hint, plus denser
 * expressions inside the refresh windows the modules contribute for the widgets on the target's enabled
 * pages ({@link RefreshWindowSource}, e.g. transit windows), compiled by {@link WindowSchedule}.
 *
 * <p>The baseline interval is rounded to the nearest divisor of an hour ({@code * /N * * * *}) or of a
 * day ({@code 0 * /N * * *}), so every period has the same length (cron cannot express "every 7 minutes"
 * across the hour). A failing source or a schedule the device would not accept falls back to the
 * baseline alone (logged), never to an error of the Kindle request.
 */
@ApplicationScoped
public class RefreshHintSchedule implements ScheduleGenerator, TargetLayouts {

    private static final Logger LOG = LogManager.getLogger(RefreshHintSchedule.class);
    private static final int[] MINUTE_STEPS = {1, 2, 3, 4, 5, 6, 10, 12, 15, 20, 30, 60};
    private static final int[] HOUR_STEPS = {1, 2, 3, 4, 6, 8, 12, 24};

    @Inject
    @Any
    private Instance<RefreshWindowSource> sources;

    @PersistenceContext(unitName = CoreModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private java.time.Clock clock;

    @Override
    public CronSchedule schedule(TargetEntity target, Instant now) {
        LocalDate today = today(target, now);
        return schedule(target, windows(target, today), today);
    }

    private static LocalDate today(TargetEntity target, Instant now) {
        return LocalDate.ofInstant(now, TargetData.zoneOrDefault(target.getTimezone()));
    }

    private static CronSchedule schedule(TargetEntity target, List<RefreshWindow> windows, LocalDate today) {
        QuietHours quiet = target.getQuietHours();
        List<String> baseline = WindowSchedule.baseline(target.getRefreshSeconds(), quiet);
        if (windows.isEmpty()) {
            return CronSchedule.of(baseline);
        }
        try {
            return CronSchedule.of(WindowSchedule.expressions(baseline, periodMinutes(target.getRefreshSeconds()),
                    quiet, windows, today));
        } catch (IllegalArgumentException e) {
            LOG.warn("Refresh windows of target {} give no valid device schedule, using the refresh hint only",
                    target.getId(), e);
            return CronSchedule.of(baseline);
        }
    }

    /**
     * The interval that applies at {@code now}: the refresh hint, or a shorter interval inside a module's refresh
     * window; inside the quiet hours (and no window) the time until the next wake-up of the schedule (their end).
     */
    @Override
    public int refreshSeconds(TargetEntity target, Instant now) {
        int hint = target.getRefreshSeconds();
        QuietHours quiet = target.getQuietHours();
        ZoneId zone = TargetData.zoneOrDefault(target.getTimezone());
        java.time.LocalDateTime local = now.atZone(zone).toLocalDateTime();
        List<RefreshWindow> windows = windows(target, local.toLocalDate());
        int dense = windows.isEmpty() ? 0 : WindowSchedule.intervalAt(windows, local, periodMinutes(hint), quiet);
        if (dense != 0) {
            return Math.min(hint, dense * 60);
        }
        if (quiet != null && quiet.contains(local.toLocalTime())) {
            Instant next = schedule(target, windows, local.toLocalDate()).next(now, zone);
            if (next != null) {
                return (int) Math.max(hint, Math.min(next.getEpochSecond() - now.getEpochSecond(), 604_800));
            }
        }
        return hint;
    }

    /**
     * The fallback expression for a device without Inkboard's next-wakeup wrapper ({@code REFRESH_SCHEDULE} in
     * env.sh, a single expression): the baseline expression with the most hours (outside the quiet hours).
     */
    public static String fallbackExpression(TargetEntity target) {
        return WindowSchedule.baseline(target.getRefreshSeconds(), target.getQuietHours()).getFirst();
    }

    /** Wake-ups of a schedule in the 7 days after {@code from}, per day. */
    public static double wakesPerDay(CronSchedule schedule, ZoneId zone, Instant from) {
        Instant end = from.plus(java.time.Duration.ofDays(7));
        int count = 0;
        Instant at = from;
        while (count < 7 * 1440 + 1) {
            Instant next = schedule.next(at, zone);
            if (next == null || next.isAfter(end)) {
                break;
            }
            count++;
            at = next;
        }
        return count / 7.0;
    }

    /**
     * The windows of the playlist (page windows with a refresh interval) and of all sources for the widgets of the
     * target's enabled, not expired pages, asked per page so that every window gets its page's date range and
     * exclusivity ({@link PlaylistRefreshWindows}): a transit page valid from next month, or pushed aside by an
     * exclusive page on a date, adds no wake-ups then.
     */
    List<RefreshWindow> windows(TargetEntity target, LocalDate today) {
        if (em == null) {
            return List.of(); // outside the container (unit tests of the refresh hint): no playlist, no modules
        }
        List<Playlist.Entry> entries = PlaylistStore.entries(em, target.getId());
        Map<String, List<RefreshWindow>> moduleWindows = new HashMap<>();
        if (sources != null && !sources.isUnsatisfied()) {
            ZoneId zone = TargetData.zoneOrDefault(target.getTimezone());
            LocalDate last = today.plusDays(WindowSchedule.HORIZON_DAYS - 1);
            List<String> pages = entries.stream()
                    .filter(entry -> entry.enabled() && !entry.expired(today)
                            && (entry.validFrom() == null || !entry.validFrom().isAfter(last)))
                    .map(Playlist.Entry::pageId).toList();
            widgetsByPage(pages).forEach((pageId, widgets) -> {
                List<RefreshWindow> windows = new ArrayList<>();
                for (RefreshWindowSource source : sources) {
                    try {
                        windows.addAll(source.refreshWindows(widgets, zone));
                    } catch (RuntimeException e) {
                        LOG.warn("Refresh windows of module {} failed; ignored for target {}", source.moduleId(),
                                target.getId(), e);
                    }
                }
                moduleWindows.put(pageId, windows);
            });
        }
        return PlaylistRefreshWindows.windows(entries, moduleWindows, today);
    }

    /** The widgets of these pages, per page (pages without widgets are left out). */
    private Map<String, List<PlacedWidget>> widgetsByPage(List<String> pages) {
        Map<String, List<PlacedWidget>> result = new LinkedHashMap<>();
        if (pages.isEmpty()) {
            return result;
        }
        em.createQuery("SELECT w FROM WidgetEntity w WHERE w.pageId IN :pages ORDER BY w.pageId, w.position",
                        WidgetEntity.class).setParameter("pages", pages).getResultList()
                .forEach(entity -> result.computeIfAbsent(entity.getPageId(), key -> new ArrayList<>())
                        .add(new PlacedWidget(entity.getType(), config(entity.getConfig()))));
        return result;
    }

    /**
     * {@link TargetLayouts} for the modules (the transit prefetch): every target with its zone and the widgets of
     * its enabled pages. Never throws for unreadable widget configurations (they become empty objects).
     */
    @Override
    public List<TargetWidgets> targets() {
        List<TargetEntity> targets = em.createQuery("SELECT t FROM TargetEntity t ORDER BY t.id", TargetEntity.class)
                .getResultList();
        List<TargetWidgets> result = new ArrayList<>();
        Instant now = clock.instant();
        for (TargetEntity target : targets) {
            result.add(new TargetWidgets(target.getId(), TargetData.zoneOrDefault(target.getTimezone()),
                    widgets(target.getId(), today(target, now))));
        }
        return result;
    }

    /** The widgets of the enabled pages whose date range is not entirely before {@code today}. */
    private List<PlacedWidget> widgets(String targetId, LocalDate today) {
        List<String> pages = em.createQuery("SELECT p.id FROM PageEntity p WHERE p.targetId = :target"
                        + " AND p.enabled = TRUE AND (p.validUntil IS NULL OR p.validUntil >= :today)", String.class)
                .setParameter("target", targetId).setParameter("today", today).getResultList();
        if (pages.isEmpty()) {
            return List.of();
        }
        List<WidgetEntity> entities = em.createQuery("SELECT w FROM WidgetEntity w WHERE w.pageId IN :pages"
                + " ORDER BY w.pageId, w.position", WidgetEntity.class).setParameter("pages", pages).getResultList();
        List<PlacedWidget> widgets = new ArrayList<>();
        for (WidgetEntity entity : entities) {
            widgets.add(new PlacedWidget(entity.getType(), config(entity.getConfig())));
        }
        return widgets;
    }

    private static JsonObject config(String text) {
        if (text == null || text.isBlank()) {
            return JsonValue.EMPTY_JSON_OBJECT;
        }
        try (JsonReader reader = Json.createReader(new StringReader(text))) {
            return reader.readObject();
        } catch (JsonException | IllegalStateException e) {
            return JsonValue.EMPTY_JSON_OBJECT;
        }
    }

    /** The baseline expression for a refresh hint in seconds. */
    public static String expression(int refreshSeconds) {
        int minutes = Math.max(1, (int) Math.round(refreshSeconds / 60.0));
        if (minutes < 45) {
            int step = nearest(MINUTE_STEPS, minutes);
            return step == 1 ? "* * * * *" : "*/" + step + " * * * *";
        }
        int hours = nearest(HOUR_STEPS, Math.max(1, (int) Math.round(minutes / 60.0)));
        if (hours == 24) {
            return "0 0 * * *";
        }
        return hours == 1 ? "0 * * * *" : "0 */" + hours + " * * *";
    }

    /** The period of {@link #expression} in minutes. */
    public static int periodMinutes(int refreshSeconds) {
        int minutes = Math.max(1, (int) Math.round(refreshSeconds / 60.0));
        if (minutes < 45) {
            return nearest(MINUTE_STEPS, minutes);
        }
        return 60 * nearest(HOUR_STEPS, Math.max(1, (int) Math.round(minutes / 60.0)));
    }

    private static int nearest(int[] steps, int value) {
        int best = steps[0];
        for (int step : steps) {
            if (Math.abs(step - value) < Math.abs(best - value)) {
                best = step;
            }
        }
        return best;
    }
}
