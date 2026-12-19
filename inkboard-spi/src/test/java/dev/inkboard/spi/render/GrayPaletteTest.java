package dev.inkboard.spi.render;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class GrayPaletteTest {

    @Test
    void sixteenLevelsAreTheKindleSteps() {
        GrayPalette palette = new GrayPalette(16);

        assertThat(palette.levels()).isEqualTo(16);
        assertThat(palette.value(0)).isZero();
        assertThat(palette.value(1)).isEqualTo(17);
        assertThat(palette.value(15)).isEqualTo(255);
        assertThat(palette.black().getRed()).isZero();
        assertThat(palette.white().getRed()).isEqualTo(255);
    }

    @Test
    void nearestMapsEveryByteOntoAPaletteValue() {
        for (int levels : new int[] {2, 4, 16, 256}) {
            GrayPalette palette = new GrayPalette(levels);
            Set<Integer> results = new TreeSet<>();
            for (int gray = 0; gray < 256; gray++) {
                int nearest = palette.nearest(gray);
                results.add(nearest);
                assertThat(Math.abs(nearest - gray)).isLessThanOrEqualTo(255 / (levels - 1) / 2 + 1);
            }
            assertThat(results).hasSize(levels);
        }
    }

    @Test
    void namedShadesAreDistinctPaletteColors() {
        GrayPalette palette = new GrayPalette(16);
        Set<Integer> shades = Set.of(palette.black().getRed(), palette.dark().getRed(), palette.medium().getRed(),
                palette.light().getRed(), palette.white().getRed());

        assertThat(shades).hasSize(5);
        for (int shade : shades) {
            assertThat(palette.nearest(shade)).isEqualTo(shade);
        }
        assertThat(palette.shade(-1).getRed()).isZero();
        assertThat(palette.shade(2).getRed()).isEqualTo(255);
    }

    @Test
    void invalidLevelCountsAreRejected() {
        assertThatThrownBy(() -> new GrayPalette(1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GrayPalette(257)).isInstanceOf(IllegalArgumentException.class);
    }
}
