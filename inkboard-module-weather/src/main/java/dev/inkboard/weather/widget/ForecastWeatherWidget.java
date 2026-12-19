package dev.inkboard.weather.widget;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter.Align;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.view.DaySummary;
import dev.inkboard.weather.view.WeatherViews;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Multi-day forecast: per local day the weekday ("Heute" for today), the date, the day icon (dominant
 * significant weather and daytime cloud cover), high and low in °C and optionally the day's precipitation in
 * mm. Days side by side in wide areas, one below the other in tall ones (or as configured). Days after today
 * that the forecast does not cover completely are left out.
 */
@ApplicationScoped
public class ForecastWeatherWidget extends WeatherWidgetBase {

    public static final String ID = "weather.forecast";

    public ForecastWeatherWidget() {
    }

    /** For tests and the gallery: a widget with its own data lookup. */
    public ForecastWeatherWidget(WeatherLookup lookup) {
        super(lookup);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return WeatherMessages.text("widget.forecast.name");
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .integer("days", WeatherMessages.text("config.days"), 5, 2, 10)
                .bool("includeToday", WeatherMessages.text("config.includeToday"), true)
                .bool("showPrecipitation", WeatherMessages.text("config.showPrecipitation"), true)
                .select("layout", WeatherMessages.text("config.layout"), "auto", List.of(
                        new ConfigOption("auto", WeatherMessages.text("config.layout.auto")),
                        new ConfigOption("columns", WeatherMessages.text("config.layout.columns")),
                        new ConfigOption("rows", WeatherMessages.text("config.layout.rows"))))
                .build();
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(4, 3);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 4);
    }

    /** The days to show: today (if wanted and present), then complete days, at most {@code days}. */
    static List<DaySummary> days(Forecast forecast, RenderContext ctx, int days, boolean includeToday) {
        LocalDate today = ctx.today();
        List<DaySummary> result = new ArrayList<>();
        for (DaySummary day : WeatherViews.daily(forecast, ctx.clock().instant(), days + 1, ctx.zone())) {
            if (result.size() == days) {
                break;
            }
            if (day.date().equals(today)) {
                if (includeToday) {
                    result.add(day);
                }
            } else if (day.complete()) {
                result.add(day);
            }
        }
        return result;
    }

    @Override
    boolean renderForecast(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx, Station station,
            Forecast forecast) {
        List<DaySummary> days = days(forecast, ctx, config.getInt("days"), config.getBoolean("includeToday"));
        if (days.isEmpty()) {
            return false;
        }
        String layout = config.getString("layout");
        boolean columns = switch (layout) {
            case "columns" -> true;
            case "rows" -> false;
            default -> area.width >= area.height;
        };
        boolean precipitation = config.getBoolean("showPrecipitation");
        if (columns) {
            int count = Math.max(1, Math.min(days.size(), area.width / Math.max(24, ctx.px(80))));
            for (int i = 0; i < count; i++) {
                int x0 = area.x + Math.floorDiv(i * area.width, count);
                int x1 = area.x + Math.floorDiv((i + 1) * area.width, count);
                separator(g, ctx, i > 0, x0, area.y, x0, area.y + area.height, area.height);
                column(g, new Rectangle(x0, area.y, x1 - x0, area.height), ctx, days.get(i), precipitation);
            }
        } else {
            int count = Math.max(1, Math.min(days.size(), area.height / Math.max(16, ctx.px(48))));
            for (int i = 0; i < count; i++) {
                int y0 = area.y + Math.floorDiv(i * area.height, count);
                int y1 = area.y + Math.floorDiv((i + 1) * area.height, count);
                separator(g, ctx, i > 0, area.x, y0, area.x + area.width, y0, area.width);
                row(g, new Rectangle(area.x, y0, area.width, y1 - y0), ctx, days.get(i), precipitation);
            }
        }
        return true;
    }

    private static void separator(Graphics2D g, RenderContext ctx, boolean draw, int x0, int y0, int x1, int y1,
            int length) {
        if (!draw) {
            return;
        }
        g.setColor(ctx.palette().light());
        g.setStroke(new BasicStroke(Math.max(1, ctx.px(2))));
        int inset = length / 10;
        if (x0 == x1) {
            g.drawLine(x0, y0 + inset, x1, y1 - inset);
        } else {
            g.drawLine(x0 + inset, y0, x1 - inset, y1);
        }
    }

    private static void column(Graphics2D g, Rectangle column, RenderContext ctx, DaySummary day,
            boolean precipitation) {
        Locale locale = ctx.locale();
        int inset = Math.max(1, ctx.px(4));
        Rectangle cell = new Rectangle(column.x + inset, column.y, Math.max(1, column.width - 2 * inset),
                column.height);
        int h = cell.height;
        int dayH = h * 17 / 100;
        int dateH = h * 11 / 100;
        int tempH = h * 18 / 100;
        int rainH = precipitation ? h * 13 / 100 : 0;
        int iconH = h - dayH - dateH - tempH - rainH;
        int y = cell.y;
        g.setColor(ctx.palette().black());
        fitLine(g, WeatherFormat.dayLabel(day.date(), ctx.today(), locale), ctx.fonts().bold(1f),
                new Rectangle(cell.x, y, cell.width, dayH), ctx.px(30), Align.CENTER);
        y += dayH;
        g.setColor(ctx.palette().dark());
        fitLine(g, WeatherFormat.date(day.date(), locale), ctx.fonts().regular(1f),
                new Rectangle(cell.x, y, cell.width, dateH), ctx.px(20), Align.CENTER);
        y += dateH;
        int iconSize = Math.max(0, Math.min(iconH - Math.max(1, ctx.px(4)), cell.width));
        paintIcon(g, new Rectangle(cell.x + (cell.width - iconSize) / 2, y + (iconH - iconSize) / 2, iconSize,
                iconSize), day.icon());
        y += iconH;
        g.setColor(ctx.palette().black());
        fitLine(g, temperatures(day), ctx.fonts().bold(1f), new Rectangle(cell.x, y, cell.width, tempH),
                ctx.px(32), Align.CENTER);
        y += tempH;
        if (precipitation && day.precipitationMm() != null) {
            g.setColor(ctx.palette().dark());
            fitLine(g, WeatherFormat.mm(day.precipitationMm(), locale), ctx.fonts().regular(1f),
                    new Rectangle(cell.x, y, cell.width, rainH), ctx.px(22), Align.CENTER);
        }
    }

    private static void row(Graphics2D g, Rectangle row, RenderContext ctx, DaySummary day, boolean precipitation) {
        Locale locale = ctx.locale();
        int inset = Math.max(1, ctx.px(3));
        Rectangle cell = new Rectangle(row.x, row.y + inset, row.width, Math.max(1, row.height - 2 * inset));
        int h = cell.height;
        int labelW = cell.width * 30 / 100;
        int iconW = Math.min(h, cell.width * 20 / 100);
        int rainW = precipitation ? cell.width * 22 / 100 : 0;
        int gap = Math.max(1, ctx.px(8));
        int tempW = cell.width - labelW - iconW - rainW - 3 * gap;

        int x = cell.x;
        g.setColor(ctx.palette().black());
        fitLine(g, WeatherFormat.dayLabel(day.date(), ctx.today(), locale), ctx.fonts().bold(1f),
                new Rectangle(x, cell.y, labelW, h * 55 / 100), ctx.px(28), Align.LEFT);
        g.setColor(ctx.palette().dark());
        fitLine(g, WeatherFormat.date(day.date(), locale), ctx.fonts().regular(1f),
                new Rectangle(x, cell.y + h * 55 / 100, labelW, h - h * 55 / 100), ctx.px(20), Align.LEFT);
        x += labelW + gap;
        paintIcon(g, new Rectangle(x, cell.y + (h - iconW) / 2, iconW, iconW), day.icon());
        x += iconW + gap;
        g.setColor(ctx.palette().black());
        fitLine(g, temperatures(day), ctx.fonts().bold(1f), new Rectangle(x, cell.y, Math.max(1, tempW), h),
                ctx.px(32), Align.LEFT);
        x += tempW + gap;
        if (precipitation && day.precipitationMm() != null && rainW > 0) {
            g.setColor(ctx.palette().dark());
            fitLine(g, WeatherFormat.mm(day.precipitationMm(), locale), ctx.fonts().regular(1f),
                    new Rectangle(x, cell.y, rainW, h), ctx.px(24), Align.RIGHT);
        }
    }

    /** {@code "9° / 3°"} (high / low). */
    static String temperatures(DaySummary day) {
        String max = day.maxTemperatureC() == null ? "–" : WeatherFormat.degrees(day.maxTemperatureC());
        String min = day.minTemperatureC() == null ? "–" : WeatherFormat.degrees(day.minTemperatureC());
        return max + " / " + min;
    }
}
