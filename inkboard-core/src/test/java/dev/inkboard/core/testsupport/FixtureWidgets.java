package dev.inkboard.core.testsupport;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.List;

/** Widget types of the test module "fixture". */
public final class FixtureWidgets {

    private FixtureWidgets() {
    }

    /** Fills its area with a configurable gray; has one field of every type. */
    @ApplicationScoped
    public static class Hello implements WidgetType {

        public static final String ID = "fixture.hello";

        @Override
        public String id() {
            return ID;
        }

        @Override
        public LocalizedText name() {
            return LocalizedText.of("Hallo", "Hello");
        }

        @Override
        public ConfigSchema configSchema() {
            return ConfigSchema.builder()
                    .text("title", LocalizedText.of("Titel", "Title"), "Hallo")
                    .textarea("notes", LocalizedText.of("Notizen", "Notes"), "")
                    .integer("count", LocalizedText.of("Anzahl", "Count"), 3, 1, 10)
                    .number("brightness", LocalizedText.of("Helligkeit", "Brightness"), 0.5, 0.0, 1.0)
                    .bool("frame", LocalizedText.of("Rahmen", "Frame"), false)
                    .select("mode", LocalizedText.of("Modus", "Mode"), "a",
                            List.of(ConfigOption.of("a", "A", "A"), ConfigOption.of("b", "B", "B")))
                    .multiSelect("tags", LocalizedText.of("Schlagworte", "Tags"), List.of("x"),
                            List.of(ConfigOption.of("x", "X", "X"), ConfigOption.of("y", "Y", "Y")))
                    .build();
        }

        @Override
        public GridSize minSize() {
            return GridSize.of(2, 2);
        }

        @Override
        public GridSize defaultSize() {
            return GridSize.of(4, 2);
        }

        @Override
        public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
            g.setColor(ctx.palette().shade(config.getJsonNumber("brightness").doubleValue()));
            g.fill(bounds);
        }
    }

    /** Draws something, then throws. */
    @ApplicationScoped
    public static class Failing implements WidgetType {

        public static final String ID = "fixture.failing";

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
            return GridSize.of(1, 1);
        }

        @Override
        public GridSize defaultSize() {
            return GridSize.of(4, 2);
        }

        @Override
        public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
            g.setColor(ctx.palette().black());
            g.fill(bounds);
            throw new IllegalStateException("fixture widget fails on purpose");
        }
    }
}
