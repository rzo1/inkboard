package dev.inkboard.weather.widget;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.spi.render.TextPainter.Align;
import dev.inkboard.weather.dwd.DwdAttribution;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.icon.WeatherIcon;
import dev.inkboard.weather.icon.WeatherIconMapper;
import dev.inkboard.weather.icon.WeatherIconPainter;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.sun.SolarPosition;
import dev.inkboard.weather.forecast.ForecastStep;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * Common part of the weather widgets: finds the data ({@link WeatherLookup}, memory only), draws a friendly
 * notice instead of the widget when there is no station or no forecast, draws the DWD attribution that DWD
 * requires under every rendering of its data, and reports the age of the shown data to the render context (it
 * drives the footer's stale marker, e.g. "Wetter 3 h alt").
 */
abstract class WeatherWidgetBase implements WidgetType {

    /** Id of the data source in the footer's stale marker. */
    static final String SOURCE_ID = "weather.mosmix";
    static final LocalizedText SOURCE_LABEL = WeatherMessages.text("source.label");

    @Inject
    WeatherLookup lookup;

    WeatherWidgetBase() {
    }

    WeatherWidgetBase(WeatherLookup lookup) {
        this.lookup = lookup;
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        WeatherData data = lookup.lookup(ctx);
        Locale locale = ctx.locale();
        if (data.station() == null) {
            String key = data.problem() == WeatherData.Problem.CATALOG_MISSING ? "catalogMissing" : "noLocation";
            notice(g, bounds, ctx, NoticeBox.Kind.INFO, WeatherMessages.get(locale, "notice." + key + ".title"),
                    WeatherMessages.get(locale, "notice." + key + ".text"));
            return;
        }
        ForecastSnapshot snapshot = data.snapshot();
        if (snapshot.forecast().isEmpty()) {
            boolean failed = snapshot.lastError() != null;
            String key = failed ? "unavailable" : "loading";
            notice(g, bounds, ctx, failed ? NoticeBox.Kind.ERROR : NoticeBox.Kind.INFO,
                    WeatherMessages.get(locale, "notice." + key + ".title"),
                    WeatherMessages.get(locale, "notice." + key + ".text", stationName(data.station())));
            return;
        }
        Forecast forecast = snapshot.forecast().get();
        reportData(ctx, forecast, data.policy());
        int pad = Math.max(1, ctx.px(6));
        Rectangle inner = new Rectangle(bounds.x + pad, bounds.y + pad, Math.max(1, bounds.width - 2 * pad),
                Math.max(1, bounds.height - 2 * pad));
        boolean stale = data.policy().isStale(forecast, snapshot.lastError() != null, ctx.clock().instant());
        String staleText = stale ? WeatherMessages.get(locale, "stale", hhmm(forecast.fetchedAt(), ctx)) : null;
        Rectangle content = attribution(g, inner, ctx, staleText);
        if (!renderForecast(g, content, config, ctx, data.station(), forecast)) {
            notice(g, bounds, ctx, NoticeBox.Kind.ERROR, WeatherMessages.get(locale, "notice.outdated.title"),
                    WeatherMessages.get(locale, "notice.outdated.text", stationName(data.station())));
        }
    }

    private static String hhmm(Instant instant, RenderContext ctx) {
        java.time.ZonedDateTime time = instant.atZone(ctx.zone());
        return String.format(Locale.ROOT, "%02d:%02d", time.getHour(), time.getMinute());
    }

    /**
     * Draws the forecast into {@code area} (the attribution is already drawn below it).
     *
     * @return {@code false} if the forecast has nothing for the current time (then a notice is drawn instead)
     */
    abstract boolean renderForecast(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx,
            Station station, Forecast forecast);

    /**
     * Reports the shown data's age for the footer. Normally the time of the last successful fetch with the
     * policy's stale age (3 h for hourly refreshes). If that is fresh but DWD stopped publishing (run older than
     * {@link RefreshPolicy#MAX_RUN_AGE}) or the forecast ends before now, that is reported instead, so the
     * footer marks every case in which {@link RefreshPolicy#isStale(Forecast, boolean, Instant)} counts the
     * data as old.
     */
    static void reportData(RenderContext ctx, Forecast forecast, RefreshPolicy policy) {
        Instant now = ctx.clock().instant();
        Instant dataTime = forecast.fetchedAt();
        Duration maxAge = policy.staleAfter();
        if (!dataTime.plus(maxAge).isBefore(now)) {
            if (forecast.issueTime().plus(RefreshPolicy.MAX_RUN_AGE).isBefore(now)) {
                dataTime = forecast.issueTime();
                maxAge = RefreshPolicy.MAX_RUN_AGE;
            } else if (forecast.validUntil().isBefore(now)) {
                dataTime = forecast.validUntil();
                maxAge = Duration.ZERO;
            }
        }
        ctx.reportData(SOURCE_ID, SOURCE_LABEL, dataTime, maxAge);
    }

    /** Draws "Quelle: Deutscher Wetterdienst" at the bottom right; returns the area above it. */
    static Rectangle attribution(Graphics2D g, Rectangle area, RenderContext ctx) {
        return attribution(g, area, ctx, null);
    }

    /**
     * Draws "Quelle: Deutscher Wetterdienst" at the bottom right and, for old data, the widget's own stale marker
     * at the left of the same line (warning sign and "Stand 06:07", the look of the departures board): the
     * attribution DWD requires always wins the room, the marker shrinks to the sign alone or is left out (the
     * footer still names the old data). Returns the area above the line.
     *
     * @param staleText the marker text, {@code null} for fresh data
     */
    static Rectangle attribution(Graphics2D g, Rectangle area, RenderContext ctx, String staleText) {
        float size = (float) Math.max(9, Math.min(ctx.px(17), area.height / 7.0));
        Font font = ctx.fonts().regular(size);
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        String text = TextPainter.ellipsize(DwdAttribution.text(ctx.locale()), metrics, area.width);
        g.setColor(ctx.palette().dark());
        int baseline = area.y + area.height - metrics.getDescent();
        TextPainter.drawLine(g, text, area.x, baseline, area.width, Align.RIGHT);
        if (staleText != null) {
            int sign = metrics.getAscent();
            int gap = Math.max(2, ctx.px(6));
            int room = area.width - TextPainter.width(metrics, text) - 2 * gap;
            if (room >= sign) {
                NoticeBox.paintWarningSign(g, area.x, baseline - sign, sign, ctx);
                String shown = TextPainter.ellipsize(staleText, metrics, room - sign - gap);
                if (shown.length() > 1) {
                    g.setColor(ctx.palette().black());
                    TextPainter.drawString(g, shown, area.x + sign + gap, baseline);
                }
            }
        }
        int used = metrics.getHeight() + Math.max(1, ctx.px(4));
        return new Rectangle(area.x, area.y, area.width, Math.max(1, area.height - used));
    }

    /** The icon of a step with day/night from the sun at the target's location (else the station's). */
    static WeatherIcon icon(ForecastStep step, Instant at, RenderContext ctx, Station station) {
        double lat = ctx.target().hasLocation() ? ctx.target().latitude() : station.latitude();
        double lon = ctx.target().hasLocation() ? ctx.target().longitude() : station.longitude();
        return WeatherIconMapper.icon(step.weatherCode(), step.iconCloudCoverPct(),
                !SolarPosition.isDaylight(lat, lon, at));
    }

    static void paintIcon(Graphics2D g, Rectangle square, WeatherIcon icon) {
        if (square.width >= 4 && square.height >= 4) {
            WeatherIconPainter.paint(g, square, icon);
        }
    }

    /** Draws one line in the largest font (up to {@code maxSize}) that fits the width, vertically centred. */
    static void fitLine(Graphics2D g, String text, Font base, Rectangle area, float maxSize, Align align) {
        if (area.height < 4 || area.width < 4 || text.isEmpty()) {
            return;
        }
        float size = Math.min(maxSize, area.height * 0.8f);
        Font font = TextPainter.fit(g, base, text, area.width, size, Math.min(size, 8f));
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        String shown = TextPainter.ellipsize(text, metrics, area.width);
        int baseline = area.y + (area.height + metrics.getAscent() - metrics.getDescent()) / 2;
        TextPainter.drawLine(g, shown, area.x, baseline, area.width, align);
    }

    static String stationName(Station station) {
        return station.name() + " (" + station.id() + ")";
    }

    /**
     * The shared notice box of all widgets ({@link NoticeBox}) in place of the widget: an info box when there is
     * nothing to show yet (no location, loading), an error box when DWD failed or the data no longer covers now.
     */
    static void notice(Graphics2D g, Rectangle bounds, RenderContext ctx, NoticeBox.Kind kind, String title,
            String text) {
        NoticeBox.paint(g, bounds, ctx, kind, title, text);
    }
}
