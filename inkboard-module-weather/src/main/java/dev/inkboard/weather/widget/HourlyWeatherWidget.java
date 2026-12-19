package dev.inkboard.weather.widget;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter.Align;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastStep;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.view.HourlyEntry;
import dev.inkboard.weather.view.WeatherViews;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Hourly strip: the next hours after the render time, one column each with the local time (the weekday at
 * midnight), the icon (day/night from the sun at the target's location), the temperature and optionally the
 * precipitation of that hour in mm. As many columns as fit the width.
 */
@ApplicationScoped
public class HourlyWeatherWidget extends WeatherWidgetBase {

    public static final String ID = "weather.hourly";

    public HourlyWeatherWidget() {
    }

    /** For tests and the gallery: a widget with its own data lookup. */
    public HourlyWeatherWidget(WeatherLookup lookup) {
        super(lookup);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return WeatherMessages.text("widget.hourly.name");
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .integer("hours", WeatherMessages.text("config.hours"), 8, 2, 24)
                .select("stepHours", WeatherMessages.text("config.stepHours"), "1", List.of(
                        new ConfigOption("1", WeatherMessages.text("config.stepHours.1")),
                        new ConfigOption("2", WeatherMessages.text("config.stepHours.2")),
                        new ConfigOption("3", WeatherMessages.text("config.stepHours.3"))))
                .bool("showPrecipitation", WeatherMessages.text("config.showPrecipitation"), true)
                .build();
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(4, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 3);
    }

    @Override
    boolean renderForecast(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx, Station station,
            Forecast forecast) {
        int hours = config.getInt("hours");
        int stepHours = Integer.parseInt(config.getString("stepHours"));
        Instant now = ctx.clock().instant();
        List<HourlyEntry> all = WeatherViews.hourly(forecast, now, hours * stepHours, ctx.zone());
        List<HourlyEntry> entries = new ArrayList<>();
        for (int i = 0; i < all.size() && entries.size() < hours; i += stepHours) {
            entries.add(all.get(i));
        }
        if (entries.isEmpty()) {
            return false;
        }
        int minColumn = Math.max(24, ctx.px(64));
        int columns = Math.max(1, Math.min(entries.size(), area.width / minColumn));
        boolean precipitation = config.getBoolean("showPrecipitation");
        Locale locale = ctx.locale();

        // row heights: time, icon, temperature, precipitation
        int h = area.height;
        int timeH = h * 18 / 100;
        int tempH = h * 22 / 100;
        int rainH = precipitation ? h * 16 / 100 : 0;
        int iconH = h - timeH - tempH - rainH;
        for (int i = 0; i < columns; i++) {
            int x0 = area.x + Math.floorDiv(i * area.width, columns);
            int x1 = area.x + Math.floorDiv((i + 1) * area.width, columns);
            Rectangle column = new Rectangle(x0, area.y, x1 - x0, h);
            if (i > 0) {
                g.setColor(ctx.palette().light());
                g.setStroke(new BasicStroke(Math.max(1, ctx.px(2))));
                g.drawLine(x0, area.y + h / 8, x0, area.y + h - h / 8);
            }
            HourlyEntry entry = entries.get(i);
            ForecastStep step = entry.step();
            int inset = Math.max(1, ctx.px(4));
            Rectangle cell = new Rectangle(column.x + inset, column.y, Math.max(1, column.width - 2 * inset), h);

            boolean midnight = entry.localTime().getHour() == 0 && entry.localTime().getMinute() == 0;
            String label = midnight ? WeatherFormat.weekday(entry.localTime().getDayOfWeek(), locale)
                    : WeatherFormat.time(entry.localTime());
            g.setColor(midnight ? ctx.palette().black() : ctx.palette().dark());
            fitLine(g, label, midnight ? ctx.fonts().bold(1f) : ctx.fonts().regular(1f),
                    new Rectangle(cell.x, cell.y, cell.width, timeH), ctx.px(28), Align.CENTER);

            int iconSize = Math.max(0, Math.min(iconH - Math.max(1, ctx.px(4)), cell.width));
            paintIcon(g, new Rectangle(cell.x + (cell.width - iconSize) / 2,
                    cell.y + timeH + (iconH - iconSize) / 2, iconSize, iconSize),
                    icon(step, step.time(), ctx, station));

            g.setColor(ctx.palette().black());
            fitLine(g, step.temperatureC() == null ? "–" : WeatherFormat.degrees(step.temperatureC()),
                    ctx.fonts().bold(1f), new Rectangle(cell.x, cell.y + timeH + iconH, cell.width, tempH),
                    ctx.px(36), Align.CENTER);
            if (precipitation && step.precipitationMm() != null && step.precipitationMm() >= 0.1) {
                g.setColor(ctx.palette().dark());
                fitLine(g, WeatherFormat.mm(step.precipitationMm(), locale), ctx.fonts().regular(1f),
                        new Rectangle(cell.x, cell.y + timeH + iconH + tempH, cell.width, rainH), ctx.px(22),
                        Align.CENTER);
            }
        }
        return true;
    }
}
