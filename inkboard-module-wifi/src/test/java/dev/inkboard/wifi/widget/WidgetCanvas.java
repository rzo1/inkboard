package dev.inkboard.wifi.widget;

import dev.inkboard.core.render.GrayImages;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;

/** One widget drawn like the core does: white 8-bit gray canvas, Inkboard's hints, clip, quantized to 16 grays. */
final class WidgetCanvas {

    static final Instant AT = Instant.parse("2026-12-19T15:00:00Z");

    private WidgetCanvas() {
    }

    static RenderContext context(Locale locale) {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, locale, ZoneId.of("Europe/Berlin"), null,
                null)).clock(Clock.fixed(AT, ZoneOffset.UTC)).build();
    }

    static JsonObject config(WidgetType type, String json) {
        return type.configSchema().resolve(Json.createReader(new StringReader(json)).readObject());
    }

    /** Renders into {@code bounds} of a {@code width × height} canvas. */
    static BufferedImage render(WidgetType type, String config, int width, int height, Rectangle bounds,
            Locale locale) {
        BufferedImage image = GrayImages.create(width, height);
        RenderContext ctx = context(locale);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(ctx.palette().white());
            g.fillRect(0, 0, width, height);
            TextPainter.applyHints(g);
            g.setColor(ctx.palette().black());
            g.setClip(bounds);
            type.render(g, new Rectangle(bounds), config(type, config), ctx);
        } finally {
            g.dispose();
        }
        GrayImages.quantize(image, ctx.palette());
        return image;
    }

    static BufferedImage render(WidgetType type, String config, int width, int height) {
        return render(type, config, width, height, new Rectangle(0, 0, width, height), Locale.GERMANY);
    }
}
