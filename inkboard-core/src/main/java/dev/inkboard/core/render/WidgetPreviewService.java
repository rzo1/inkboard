package dev.inkboard.core.render;

import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.WidgetPreviews;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * The core's {@link WidgetPreviews}: one widget alone, rendered exactly like
 * {@code POST /api/admin/targets/{id}/widget-preview.png} (same {@link PageRenderer}, context and
 * PNG encoding), but drawn by a widget type the caller passes in. Does not count as a device visit.
 */
@ApplicationScoped
public class WidgetPreviewService implements WidgetPreviews {

    @Inject
    private RenderService render;

    @Inject
    private TargetService targets;

    @Inject
    private Clock clock;

    @Override
    public byte[] widgetPng(WidgetType type, JsonObject config, int w, int h, String targetId, Locale locale,
            Instant at) {
        Clock renderClock = at == null ? clock : Clock.fixed(at, ZoneOffset.UTC);
        TargetData data;
        Integer battery = null;
        Boolean charging = null;
        Long lastSeen = null;
        if (targetId == null) {
            data = TargetData.defaults(null);
        } else {
            Optional<TargetEntity> target = targets.findTarget(targetId);
            if (target.isEmpty()) {
                throw new NoSuchElementException("Target not found");
            }
            data = TargetData.of(target.get());
            battery = target.get().getLastBattery();
            charging = target.get().getLastCharging();
            lastSeen = target.get().getLastSeenMs();
        }
        if (locale != null) {
            data = new TargetData(data.name(), data.width(), data.height(), data.rotation(), data.grayLevels(),
                    locale.toLanguageTag(), data.timezone(), data.latitude(), data.longitude(), data.refreshSeconds(),
                    data.footerEnabled(), data.footerCorner(), data.footerBattery());
        }
        // a preview: with the target's id (per-target widget state is shown), never a device render
        RenderContext ctx = RenderService.context(targetId, data, battery, charging,
                lastSeen, renderClock, render.currentPersons());
        WidgetData widget = new WidgetData("preview", type.id(), 0, 0, Math.max(1, Math.min(GridSize.COLUMNS, w)),
                Math.max(1, Math.min(1000, h)), config == null ? null : config.toString());
        return render.widgetPng(widget, type, ctx, data.footer());
    }
}
