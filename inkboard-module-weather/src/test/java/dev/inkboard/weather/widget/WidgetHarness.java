package dev.inkboard.weather.widget;

import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.weather.TestFixtures;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.station.Station;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.StringReader;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Renders a widget like the core does (gray canvas, hints, clip, resolved config, quantization). */
final class WidgetHarness {

    /** Sunday 6 December 2026, 14:05 in Berlin: inside the fixture forecast (issued 09 UTC). */
    static final Instant NOW = Instant.parse("2026-12-06T13:05:00Z");
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** Lauffen am Neckar. */
    static final double LAT = 49.07;
    static final double LON = 9.15;

    private WidgetHarness() {
    }

    static RenderContext context(Instant now, Locale locale, Double lat, Double lon) {
        return context(now, locale, lat, lon, 1072, 1448);
    }

    static RenderContext context(Instant now, Locale locale, Double lat, Double lon, int width, int height) {
        RenderTarget target = new RenderTarget(width, height, 0, 16, locale, BERLIN, lat, lon);
        return RenderContext.builder(target).targetId("target-1").clock(Clock.fixed(now, ZoneOffset.UTC)).build();
    }

    static RenderContext context(Instant now) {
        return context(now, Locale.GERMANY, LAT, LON);
    }

    static Forecast forecast() {
        return TestFixtures.q246Forecast();
    }

    static Station station() {
        return TestFixtures.q246();
    }

    /** Fresh data: fetched 10:20 UTC. */
    static WeatherLookup fresh() {
        return data(forecast(), ForecastSnapshot.Status.FRESH, null);
    }

    static WeatherLookup data(Forecast forecast, ForecastSnapshot.Status status, String lastError) {
        return ctx -> WeatherData.of(forecast.station(), new ForecastSnapshot(Optional.of(forecast), status,
                Duration.between(forecast.fetchedAt(), ctx.clock().instant()).abs(), forecast.fetchedAt(), lastError,
                false), RefreshPolicy.defaults());
    }

    static WeatherLookup missing(String lastError) {
        Station station = station();
        return ctx -> WeatherData.of(station, new ForecastSnapshot(Optional.empty(), ForecastSnapshot.Status.MISSING,
                null, lastError == null ? null : NOW, lastError, false), RefreshPolicy.defaults());
    }

    static WeatherLookup problem(WeatherData.Problem problem) {
        return ctx -> WeatherData.problem(problem, RefreshPolicy.defaults());
    }

    static JsonObject config(WidgetType widget, String json) {
        try (var reader = Json.createReader(new StringReader(json))) {
            return widget.configSchema().resolve(reader.readObject());
        }
    }

    static BufferedImage render(WidgetType widget, Rectangle bounds, String config, RenderContext ctx) {
        BufferedImage canvas = new BufferedImage(Math.max(1, bounds.x + bounds.width),
                Math.max(1, bounds.y + bounds.height), BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setColor(ctx.palette().white());
            g.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
            TextPainter.applyHints(g);
            g.setClip(bounds);
            widget.render(g, new Rectangle(bounds), config(widget, config), ctx);
        } finally {
            g.dispose();
        }
        quantize(canvas, ctx);
        return canvas;
    }

    static void quantize(BufferedImage image, RenderContext ctx) {
        byte[] data = pixels(image);
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) ctx.palette().nearest(data[i] & 0xFF);
        }
    }

    static byte[] pixels(BufferedImage image) {
        return ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
    }

    static Set<Integer> grays(BufferedImage image) {
        Set<Integer> grays = new TreeSet<>();
        for (byte b : pixels(image)) {
            grays.add(b & 0xFF);
        }
        return grays;
    }

    /** Share of non-white pixels inside a rectangle. */
    static double ink(BufferedImage image, Rectangle area) {
        long dark = 0;
        long total = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                total++;
                if ((image.getRaster().getSample(x, y, 0)) < 250) {
                    dark++;
                }
            }
        }
        return total == 0 ? 0 : dark / (double) total;
    }
}
