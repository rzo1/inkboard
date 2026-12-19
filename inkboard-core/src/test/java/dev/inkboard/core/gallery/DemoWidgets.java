package dev.inkboard.core.gallery;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Duration;

/** Gallery-only widgets: a data source that reports its data age, and one that fails. */
final class DemoWidgets {

    static final InkboardModule MODULE = new InkboardModule() {
        @Override
        public String id() {
            return "demo";
        }

        @Override
        public String migrationLocation() {
            return null;
        }
    };

    private DemoWidgets() {
    }

    /** Pretends to show weather data of a configurable age (expected: at most one hour old). */
    static final class Weather implements WidgetType {

        static final String ID = "demo.weather";

        @Override
        public String id() {
            return ID;
        }

        @Override
        public LocalizedText name() {
            return LocalizedText.of("Wetter (Demo)", "Weather (demo)");
        }

        @Override
        public ConfigSchema configSchema() {
            return ConfigSchema.builder()
                    .integer("ageMinutes", LocalizedText.same("age"), 10, 0, 100_000)
                    .build();
        }

        @Override
        public GridSize minSize() {
            return GridSize.of(2, 2);
        }

        @Override
        public GridSize defaultSize() {
            return GridSize.of(6, 3);
        }

        @Override
        public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
            int age = config.getInt("ageMinutes");
            ctx.reportData("demo.weather", LocalizedText.of("Wetter", "Weather"),
                    ctx.clock().instant().minus(Duration.ofMinutes(age)), Duration.ofHours(1));
            g.setColor(ctx.palette().light());
            g.fill(bounds);
            g.setColor(ctx.palette().black());
            g.setFont(ctx.fonts().bold(ctx.px(64)));
            boolean german = "de".equals(ctx.locale().getLanguage());
            TextPainter.drawLines(g, java.util.List.of("7 °C", german ? "bewölkt" : "cloudy"),
                    new Rectangle(bounds.x + ctx.px(24), bounds.y + ctx.px(24), bounds.width - ctx.px(48),
                            bounds.height - ctx.px(48)), TextPainter.Align.LEFT);
        }
    }

    /** Always fails: shows the error box. */
    static final class Broken implements WidgetType {

        static final String ID = "demo.broken";

        @Override
        public String id() {
            return ID;
        }

        @Override
        public LocalizedText name() {
            return LocalizedText.of("Kaputtes Widget", "Broken widget");
        }

        @Override
        public ConfigSchema configSchema() {
            return ConfigSchema.EMPTY;
        }

        @Override
        public GridSize minSize() {
            return GridSize.of(2, 2);
        }

        @Override
        public GridSize defaultSize() {
            return GridSize.of(6, 3);
        }

        @Override
        public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
            throw new IllegalStateException("demo failure");
        }
    }
}
