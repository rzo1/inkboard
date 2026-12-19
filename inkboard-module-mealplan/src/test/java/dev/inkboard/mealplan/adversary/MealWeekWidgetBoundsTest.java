package dev.inkboard.mealplan.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.mealplan.demo.MealPlanDemoData;
import dev.inkboard.mealplan.domain.LocalizedName;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.testsupport.InMemoryWidgetData;
import dev.inkboard.mealplan.testsupport.Renders;
import dev.inkboard.mealplan.widget.MealWeekWidget;
import dev.inkboard.spi.render.RenderContext;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Adversary M4 round 1: the widget must stay inside its bounds by itself ("no overflow outside the
 * bounds"), at the minimum size and at the extremes (forced table, many slots, very long words).
 * Rendered directly, without the core's clip, onto a white canvas with a margin around the bounds;
 * every pixel outside the bounds must still be white.
 */
class MealWeekWidgetBoundsTest {

    private static final int MARGIN = 120;

    @ParameterizedTest(name = "{0}: {1}x{2} style={3} slots={4}")
    @CsvSource({
            "min-size-auto,   268, 260, auto,  3",
            "min-size-table,  268, 260, table, 3",
            "min-size-list,   268, 260, list,  3",
            "many-slots-tbl, 1060, 600, table, 12",
            "many-slots-min,  268, 260, table, 12",
            "tall-narrow,     268, 1400, table, 3",
    })
    void nothingIsDrawnOutsideTheWidgetBounds(String name, int width, int height, String style, int slotCount) {
        assertInside(width, height, style, slotCount);
    }

    /**
     * MINOR (fixed, runs by default): reachable sizes (targets may be as small as 100 px, e.g. a 3x3 widget on a 600x800 Kindle 4
     * is about 150x140; a 12x1 strip on a landscape target) where the table draws below its bounds:
     * the row height is smaller than one text line, but {@code maxLines} is at least 1 and the header
     * is always drawn. The core clips, so the visible effect is text cut through the middle at the
     * bottom edge instead of fewer, whole rows.
     */
    @ParameterizedTest(name = "{0}: {1}x{2} style={3} slots={4}")
    @CsvSource({
            "small-target-3x3-table, 150, 140, table, 3",
            "tiny-table,             120,  90, table, 3",
            "wide-flat,             1060, 120, auto,  3",
    })
    void minorSmallWidgetsStayInsideTheirBounds(String name, int width, int height, String style, int slotCount) {
        assertInside(width, height, style, slotCount);
    }

    private static void assertInside(int width, int height, String style, int slotCount) {
        List<MealSlot> slots = new ArrayList<>();
        List<MealEntry> entries = new ArrayList<>();
        LocalDate monday = MealPlanDemoData.CURRENT_WEEK.monday();
        for (int s = 0; s < slotCount; s++) {
            String id = "s" + s;
            slots.add(new MealSlot(id, LocalizedName.of("Zwischenmahlzeit Nummer " + s + " Überlänge", null),
                    (s + 1) * 10, true));
            for (int d = 0; d < 7; d++) {
                entries.add(MealEntry.of(monday.plusDays(d), id,
                        "Rindfleischsuppenwürzeüberschussverordnungsentwurf mit Kartoffelsalat und Würstchen " + d));
            }
        }
        InMemoryWidgetData data = new InMemoryWidgetData(slots, entries);
        MealWeekWidget widget = new MealWeekWidget(data);
        RenderContext ctx = Renders.context(Renders.target("de-DE", 0), MealPlanDemoData.NOW);

        BufferedImage canvas = new BufferedImage(width + 2 * MARGIN, height + 2 * MARGIN, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = canvas.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        Rectangle bounds = new Rectangle(MARGIN, MARGIN, width, height);
        JsonObject config = Json.createReader(new StringReader("{\"style\":\"" + style + "\"}")).readObject();
        widget.render(g, bounds, config, ctx);
        g.dispose();

        int outside = 0;
        int[] px = new int[1];
        for (int y = 0; y < canvas.getHeight(); y++) {
            for (int x = 0; x < canvas.getWidth(); x++) {
                if (!bounds.contains(x, y) && canvas.getRaster().getPixel(x, y, px)[0] != 255) {
                    outside++;
                }
            }
        }
        assertThat(outside).as("non-white pixels outside the widget bounds %s", bounds).isZero();
    }
}
