package dev.inkboard.core.render;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.module.ModuleCatalog;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.testsupport.FixtureWidgets;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.render.RenderContext;
import java.awt.image.BufferedImage;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

/** Renderer, registry and contexts for plain unit tests (no container). */
public final class RenderFixtures {

    /** Saturday, 6 December 2025, 13:52 in Berlin (the example of the footer specification). */
    public static final Instant SATURDAY = Instant.parse("2025-12-06T12:52:00Z");

    private RenderFixtures() {
    }

    public static ModuleRegistry registry() {
        InkboardModule fixture = new InkboardModule() {
            @Override
            public String id() {
                return "fixture";
            }

            @Override
            public String migrationLocation() {
                return null;
            }
        };
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), fixture),
                List.of(new ClockWidget(), new TextWidget(), new BatteryWidget(), new FixtureWidgets.Hello(),
                        new FixtureWidgets.Failing()),
                location -> true);
        if (!result.problems().isEmpty()) {
            throw new IllegalStateException(result.problems().toString());
        }
        return new ModuleRegistry(result.catalog());
    }

    public static PageRenderer renderer() {
        return new PageRenderer(registry());
    }

    public static TargetData target(String locale, int rotation) {
        TargetData defaults = TargetData.defaults("Test");
        return new TargetData(defaults.name(), defaults.width(), defaults.height(), rotation, defaults.grayLevels(),
                locale, defaults.timezone(), null, null, defaults.refreshSeconds(), true, "bottom-right", false);
    }

    public static RenderContext context(String locale, int rotation, Instant now, Integer battery, Boolean charging) {
        return RenderService.context(target(locale, rotation), battery, charging, null,
                Clock.fixed(now, ZoneOffset.UTC));
    }

    public static RenderContext context(String locale) {
        return context(locale, 0, SATURDAY, null, null);
    }

    public static WidgetData widget(String type, int x, int y, int w, int h, String config) {
        return new WidgetData("w-" + type + "-" + x + "-" + y, type, x, y, w, h, config);
    }

    public static int gray(BufferedImage image, int x, int y) {
        return image.getRaster().getSample(x, y, 0);
    }

    /** Number of pixels darker than mid gray in an area. */
    public static int darkPixels(BufferedImage image, int x0, int y0, int width, int height) {
        int count = 0;
        for (int y = y0; y < y0 + height; y++) {
            for (int x = x0; x < x0 + width; x++) {
                if (gray(image, x, y) < 128) {
                    count++;
                }
            }
        }
        return count;
    }
}
