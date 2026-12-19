package dev.inkboard.photo.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ResamplerTest {

    private static float[][] run(float[][] source, int dw, int dh) {
        int sw = source[0].length;
        int sh = source.length;
        float[][] out = new float[dh][];
        List<Integer> order = new ArrayList<>();
        Resampler.resample(sw, sh, 1, (y, row) -> System.arraycopy(source[y], 0, row, 0, sw), dw, dh, (y, row) -> {
            order.add(y);
            out[y] = row.clone();
        });
        assertThat(order).as("rows arrive in order").isSorted().hasSize(dh);
        return out;
    }

    @Test
    void aConstantPictureStaysConstant() {
        float[][] source = new float[37][53];
        for (float[] row : source) {
            java.util.Arrays.fill(row, 0.42f);
        }
        for (int[] size : new int[][] {{10, 7}, {53, 37}, {100, 80}, {1, 1}, {17, 3}}) {
            for (float[] row : run(source, size[0], size[1])) {
                for (float v : row) {
                    assertThat(v).isCloseTo(0.42f, within(1e-5f));
                }
            }
        }
    }

    @Test
    void halvingAveragesTwoByTwoBlocks() {
        float[][] source = {{0, 1, 0, 0}, {1, 0, 0, 0}, {1, 1, 1, 1}, {1, 1, 0, 0}};
        float[][] out = run(source, 2, 2);
        assertThat(out[0][0]).isCloseTo(0.5f, within(1e-6f));
        assertThat(out[0][1]).isCloseTo(0f, within(1e-6f));
        assertThat(out[1][0]).isCloseTo(1f, within(1e-6f));
        assertThat(out[1][1]).isCloseTo(0.5f, within(1e-6f));
    }

    @Test
    void nonIntegerRatiosKeepTheMean() {
        float[][] source = new float[30][40];
        double sum = 0;
        for (int y = 0; y < 30; y++) {
            for (int x = 0; x < 40; x++) {
                source[y][x] = ((x * 7 + y * 13) % 17) / 16f;
                sum += source[y][x];
            }
        }
        float[][] out = run(source, 13, 11);
        double outSum = 0;
        for (float[] row : out) {
            for (float v : row) {
                outSum += v;
            }
        }
        assertThat(outSum / (13 * 11)).isCloseTo(sum / (30 * 40), within(1e-4));
    }

    @Test
    void upscalingInterpolates() {
        float[][] out = run(new float[][] {{0, 1}}, 4, 1);
        assertThat(out[0][0]).isCloseTo(0f, within(1e-6f));
        assertThat(out[0][1]).isCloseTo(0.25f, within(1e-6f));
        assertThat(out[0][2]).isCloseTo(0.75f, within(1e-6f));
        assertThat(out[0][3]).isCloseTo(1f, within(1e-6f));
    }

    @Test
    void srgbRoundTripsAndLuminanceUsesRec709() {
        for (int v = 0; v < 256; v++) {
            assertThat(Srgb.to8bit(Srgb.linear(v))).isEqualTo(v);
        }
        assertThat(Srgb.luminance(0xFF0000)).isCloseTo(0.2126f, within(1e-4f));
        assertThat(Srgb.luminance(0x00FF00)).isCloseTo(0.7152f, within(1e-4f));
        assertThat(Srgb.luminance(0x0000FF)).isCloseTo(0.0722f, within(1e-4f));
        assertThat(Srgb.perceptual(Srgb.linear(128))).isCloseTo(128 / 255f, within(1e-3f));
    }

    @Test
    void orientationsMapTheTopLeftCorner() {
        int[] data = new int[6]; // 3 x 2
        data[0] = 1;
        Orientation.Pixels source = new Orientation.Pixels(3, 2, data);
        int[][] expected = {{0, 0}, {0, 0}, {2, 0}, {2, 1}, {0, 1}, {0, 0}, {1, 0}, {1, 2}, {0, 2}};
        for (int o = 1; o <= 8; o++) {
            Orientation.Pixels out = Orientation.apply(source, o);
            int index = -1;
            for (int i = 0; i < out.data().length; i++) {
                if (out.data()[i] == 1) {
                    index = i;
                }
            }
            assertThat(new int[] {index % out.width(), index / out.width()}).as("orientation %d", o)
                    .containsExactly(expected[o]);
            assertThat(out.width()).isEqualTo(Orientation.swapsAxes(o) ? 2 : 3);
        }
    }
}
