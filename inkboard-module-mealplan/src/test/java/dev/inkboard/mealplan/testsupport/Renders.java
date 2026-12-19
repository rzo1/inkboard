package dev.inkboard.mealplan.testsupport;

import dev.inkboard.core.module.ModuleCatalog;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.CoreModule;
import dev.inkboard.mealplan.MealPlanModule;
import dev.inkboard.mealplan.widget.MealWeekWidget;
import dev.inkboard.spi.render.RenderContext;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.TreeSet;

/**
 * Renders through the core's production pipeline ({@link PageRenderer}: grid, clipping, error box,
 * footer, quantization), as the Kindle endpoint and the preview do.
 */
public final class Renders {

    private Renders() {
    }

    public static PageRenderer renderer(MealWeekWidget widget) {
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), new MealPlanModule()),
                List.of(new ClockWidget(), widget), location -> true);
        if (!result.problems().isEmpty()) {
            throw new IllegalStateException(result.problems().toString());
        }
        return new PageRenderer(new ModuleRegistry(result.catalog()));
    }

    /** Target "Küche": 1072 x 1448, 16 grays, Europe/Berlin, in the given locale and rotation. */
    public static TargetData target(String locale, int rotation) {
        TargetData d = TargetData.defaults("Küche");
        return new TargetData(d.name(), d.width(), d.height(), rotation, d.grayLevels(), locale, "Europe/Berlin",
                null, null, d.refreshSeconds(), true, "bottom-right", false);
    }

    public static RenderContext context(TargetData target, Instant at) {
        return RenderService.context(target, 80, false, at.toEpochMilli(), Clock.fixed(at, ZoneOffset.UTC));
    }

    public static WidgetData widget(String type, int x, int y, int w, int h, String config) {
        return new WidgetData(type + "@" + x + "," + y, type, x, y, w, h, config);
    }

    public static BufferedImage page(PageRenderer renderer, List<WidgetData> widgets, RenderContext ctx) {
        return renderer.renderPage(widgets, ctx, FooterSettings.DEFAULT);
    }

    /** Distinct 8-bit gray values of an image. */
    public static TreeSet<Integer> grays(BufferedImage image) {
        Raster raster = image.getRaster();
        TreeSet<Integer> values = new TreeSet<>();
        int[] pixel = new int[raster.getNumBands()];
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                values.add(raster.getPixel(x, y, pixel)[0]);
            }
        }
        return values;
    }

    /** Raw pixels of a gray image, for byte-for-byte comparisons. */
    public static byte[] pixels(BufferedImage image) {
        return (byte[]) image.getRaster().getDataElements(0, 0, image.getWidth(), image.getHeight(), null);
    }
}
