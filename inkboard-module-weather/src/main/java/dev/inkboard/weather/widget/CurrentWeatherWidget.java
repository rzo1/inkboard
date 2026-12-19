package dev.inkboard.weather.widget;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter.Align;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastStep;
import dev.inkboard.weather.icon.WeatherIcon;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.view.DaySummary;
import dev.inkboard.weather.view.WeatherViews;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Current conditions: icon (day/night from the sun at the target's location), temperature in °C, the
 * condition's name, optionally today's low/high, wind (km/h and direction) and precipitation of the last hour
 * (mm), plus the DWD attribution. "Current" is the forecast step closest to the render time.
 */
@ApplicationScoped
public class CurrentWeatherWidget extends WeatherWidgetBase {

    public static final String ID = "weather.current";

    public CurrentWeatherWidget() {
    }

    /** For tests and the gallery: a widget with its own data lookup. */
    public CurrentWeatherWidget(WeatherLookup lookup) {
        super(lookup);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return WeatherMessages.text("widget.current.name");
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .bool("showDetails", WeatherMessages.text("config.showDetails"), true)
                .bool("showTodayRange", WeatherMessages.text("config.showTodayRange"), true)
                .bool("showStation", WeatherMessages.text("config.showStation"), false)
                .build();
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(3, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(5, 3);
    }

    @Override
    boolean renderForecast(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx, Station station,
            Forecast forecast) {
        Instant now = ctx.clock().instant();
        Optional<ForecastStep> current = WeatherViews.current(forecast, now);
        if (current.isEmpty()) {
            return false;
        }
        ForecastStep step = current.get();
        Locale locale = ctx.locale();
        WeatherIcon icon = icon(step, now, ctx, station);

        Rectangle rest = new Rectangle(area);
        if (config.getBoolean("showStation")) {
            int h = Math.max(10, Math.min(ctx.px(30), rest.height / 6));
            g.setColor(ctx.palette().dark());
            fitLine(g, station.name(), ctx.fonts().bold(1f), new Rectangle(rest.x, rest.y, rest.width, h), h,
                    Align.LEFT);
            rest = new Rectangle(rest.x, rest.y + h, rest.width, rest.height - h);
        }

        List<String> details = new ArrayList<>();
        if (config.getBoolean("showTodayRange")) {
            DaySummary today = WeatherViews.summarize(forecast, ctx.today(), ctx.zone());
            if (today.minTemperatureC() != null && today.maxTemperatureC() != null) {
                details.add(WeatherMessages.get(locale, "range", WeatherFormat.degrees(today.minTemperatureC()),
                        WeatherFormat.degrees(today.maxTemperatureC())));
            }
        }
        if (config.getBoolean("showDetails")) {
            if (step.windSpeedKmh() != null) {
                String wind = WeatherFormat.kmh(step.windSpeedKmh());
                if (step.windDirectionDeg() != null && step.windSpeedKmh() >= 1) {
                    wind += " " + WeatherFormat.compass(step.windDirectionDeg(), locale);
                }
                details.add(WeatherMessages.get(locale, "wind", wind));
            }
            if (step.precipitationMm() != null) {
                String precipitation = WeatherFormat.mm(step.precipitationMm(), locale);
                Double probability = step.displayPrecipitationProbabilityPct();
                if (probability != null) {
                    precipitation += " · " + WeatherFormat.percent(probability);
                }
                details.add(WeatherMessages.get(locale, "precipitation", precipitation));
            }
        }

        // details below the main row, one line each, as many as fit
        int lineHeight = Math.max(10, Math.min(ctx.px(30), rest.height / 6));
        int maxDetailLines = Math.max(0, (rest.height / 2) / lineHeight);
        int detailLines = Math.min(details.size(), maxDetailLines);
        Rectangle main = new Rectangle(rest.x, rest.y, rest.width, rest.height - detailLines * lineHeight);

        int iconSize = Math.max(0, Math.min(main.height, main.width * 2 / 5));
        paintIcon(g, new Rectangle(main.x, main.y + (main.height - iconSize) / 2, iconSize, iconSize), icon);
        int gap = ctx.px(12);
        Rectangle text = new Rectangle(main.x + iconSize + gap, main.y, main.width - iconSize - gap, main.height);
        if (text.width > 8) {
            int tempHeight = text.height * 3 / 5;
            g.setColor(ctx.palette().black());
            String temperature = step.temperatureC() == null ? "–" : WeatherFormat.celsius(step.temperatureC());
            fitLine(g, temperature, ctx.fonts().bold(1f), new Rectangle(text.x, text.y, text.width, tempHeight),
                    ctx.px(110), Align.LEFT);
            g.setColor(ctx.palette().dark());
            fitLine(g, WeatherFormat.condition(icon, locale), ctx.fonts().regular(1f),
                    new Rectangle(text.x, text.y + tempHeight, text.width, text.height - tempHeight), ctx.px(34),
                    Align.LEFT);
        }
        g.setColor(ctx.palette().black());
        for (int i = 0; i < detailLines; i++) {
            fitLine(g, details.get(i), ctx.fonts().regular(1f),
                    new Rectangle(rest.x, main.y + main.height + i * lineHeight, rest.width, lineHeight),
                    lineHeight * 0.85f, Align.LEFT);
        }
        return true;
    }
}
