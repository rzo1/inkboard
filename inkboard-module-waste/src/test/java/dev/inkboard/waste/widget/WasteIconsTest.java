package dev.inkboard.waste.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.GrayPalette;
import dev.inkboard.waste.type.WasteType;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** The icons are distinguishable without color: different shapes and fills, few grays, inside their square. */
class WasteIconsTest {

    private static final GrayPalette PALETTE = new GrayPalette(16);

    private static BufferedImage icon(WasteType type, int size, boolean antialias) {
        BufferedImage image = new BufferedImage(size + 20, size + 20, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        if (antialias) {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        }
        WasteIcons.paint(g, type, 10, 10, size, PALETTE);
        g.dispose();
        return image;
    }

    @Test
    void everyTypeHasItsOwnPicture() {
        Map<String, WasteType> seen = new HashMap<>();
        for (WasteType type : WasteType.values()) {
            BufferedImage image = icon(type, 48, false);
            StringBuilder signature = new StringBuilder();
            for (int y = 0; y < image.getHeight(); y += 2) {
                for (int x = 0; x < image.getWidth(); x += 2) {
                    signature.append((char) (image.getRaster().getSample(x, y, 0) / 64));
                }
            }
            assertThat(seen.put(signature.toString(), type)).as("same picture as another type: " + type).isNull();
        }
    }

    @Test
    void withoutAntialiasingOnlyPaletteGraysAreUsedAndNothingLeavesTheSquare() {
        Set<Integer> palette = new TreeSet<>();
        for (int i = 0; i < PALETTE.levels(); i++) {
            palette.add(PALETTE.value(i));
        }
        for (WasteType type : WasteType.values()) {
            BufferedImage image = icon(type, 64, false);
            Set<Integer> used = new TreeSet<>();
            int ink = 0;
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    int value = image.getRaster().getSample(x, y, 0);
                    used.add(value);
                    boolean inside = x >= 8 && y >= 8 && x < 76 && y < 76;
                    if (!inside) {
                        assertThat(value).as(type + " outside its square at " + x + "," + y).isEqualTo(255);
                    }
                    if (value < 128) {
                        ink++;
                    }
                }
            }
            assertThat(palette).as(type.name()).containsAll(used);
            assertThat(used.size()).as(type.name()).isLessThanOrEqualTo(6);
            assertThat(ink).as(type + " draws an outline").isGreaterThan(64);
        }
    }

    @Test
    void smallIconsStillDraw() {
        for (WasteType type : WasteType.values()) {
            BufferedImage image = icon(type, 16, true);
            int ink = 0;
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    if (image.getRaster().getSample(x, y, 0) < 160) {
                        ink++;
                    }
                }
            }
            assertThat(ink).as(type.name()).isGreaterThan(10);
        }
    }
}
