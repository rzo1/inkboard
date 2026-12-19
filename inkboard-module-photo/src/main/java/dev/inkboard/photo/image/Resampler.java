package dev.inkboard.photo.image;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * High-quality separable resampling in linear light, streaming: source rows are pulled one by one and finished
 * destination rows are pushed one by one, so a large picture is never held as a float plane. Downscaling uses an
 * area-average (box) filter, which is exact for any ratio and free of aliasing; upscaling uses linear
 * interpolation (tent). Deterministic.
 */
public final class Resampler {

    /** Supplies source rows: {@code channels} linear values per pixel, {@code width} pixels. */
    @FunctionalInterface
    public interface RowSource {

        void row(int y, float[] out);
    }

    /** Receives finished destination rows ({@code channels} linear values per pixel); the array is reused. */
    @FunctionalInterface
    public interface RowSink {

        void row(int y, float[] values);
    }

    private Resampler() {
    }

    /** The contributions of source pixels to one destination pixel. */
    record Weights(int first, float[] weights) {
    }

    /** Filter weights of one axis: for every destination index the source range and normalized weights. */
    static Weights[] weights(int source, int destination) {
        if (source < 1 || destination < 1) {
            throw new IllegalArgumentException("sizes must be positive");
        }
        Weights[] result = new Weights[destination];
        double ratio = source / (double) destination;
        for (int i = 0; i < destination; i++) {
            if (destination <= source) {
                // box: the destination pixel covers [i * ratio, (i + 1) * ratio) of the source
                double from = i * ratio;
                double to = (i + 1) * ratio;
                int first = (int) Math.floor(from);
                int last = Math.min(source - 1, (int) Math.ceil(to) - 1);
                float[] w = new float[last - first + 1];
                double sum = 0;
                for (int s = first; s <= last; s++) {
                    double overlap = Math.min(to, s + 1.0) - Math.max(from, s);
                    w[s - first] = (float) Math.max(0, overlap);
                    sum += w[s - first];
                }
                normalize(w, sum);
                result[i] = new Weights(first, w);
            } else {
                // tent: linear interpolation between the two nearest source centers
                double center = (i + 0.5) * ratio - 0.5;
                int left = (int) Math.floor(center);
                double frac = center - left;
                int a = Math.max(0, Math.min(source - 1, left));
                int b = Math.max(0, Math.min(source - 1, left + 1));
                if (a == b) {
                    result[i] = new Weights(a, new float[] {1f});
                } else {
                    result[i] = new Weights(a, new float[] {(float) (1 - frac), (float) frac});
                }
            }
        }
        return result;
    }

    private static void normalize(float[] w, double sum) {
        if (sum <= 0) {
            w[0] = 1f;
            return;
        }
        for (int k = 0; k < w.length; k++) {
            w[k] = (float) (w[k] / sum);
        }
    }

    /**
     * Resamples a {@code srcWidth x srcHeight} picture of {@code channels} values per pixel to
     * {@code dstWidth x dstHeight}. Destination rows arrive at the sink in order 0, 1, 2, ...
     */
    public static void resample(int srcWidth, int srcHeight, int channels, RowSource source, int dstWidth,
            int dstHeight, RowSink sink) {
        Weights[] horizontal = weights(srcWidth, dstWidth);
        Weights[] vertical = weights(srcHeight, dstHeight);
        // last source row each destination row needs
        int[] lastSource = new int[dstHeight];
        for (int j = 0; j < dstHeight; j++) {
            lastSource[j] = vertical[j].first() + vertical[j].weights().length - 1;
        }
        float[] in = new float[srcWidth * channels];
        float[] scaled = new float[dstWidth * channels];
        Deque<float[]> pool = new ArrayDeque<>();
        float[][] accumulators = new float[dstHeight][];
        int nextOut = 0;
        int firstOpen = 0;
        for (int y = 0; y < srcHeight && nextOut < dstHeight; y++) {
            // only read source rows some destination row needs
            boolean needed = false;
            for (int j = firstOpen; j < dstHeight && vertical[j].first() <= y; j++) {
                if (lastSource[j] >= y) {
                    needed = true;
                    break;
                }
            }
            if (!needed) {
                continue;
            }
            source.row(y, in);
            horizontal(in, scaled, horizontal, channels);
            for (int j = firstOpen; j < dstHeight && vertical[j].first() <= y; j++) {
                if (lastSource[j] < y) {
                    continue;
                }
                float weight = vertical[j].weights()[y - vertical[j].first()];
                float[] acc = accumulators[j];
                if (acc == null) {
                    acc = pool.isEmpty() ? new float[dstWidth * channels] : pool.pop();
                    java.util.Arrays.fill(acc, 0f);
                    accumulators[j] = acc;
                }
                for (int k = 0; k < acc.length; k++) {
                    acc[k] += weight * scaled[k];
                }
            }
            // rows whose sources are all in
            while (nextOut < dstHeight && lastSource[nextOut] <= y) {
                float[] done = accumulators[nextOut];
                if (done == null) {
                    done = new float[dstWidth * channels];
                }
                sink.row(nextOut, done);
                accumulators[nextOut] = null;
                pool.push(done);
                nextOut++;
            }
            firstOpen = nextOut;
        }
        while (nextOut < dstHeight) {
            float[] done = accumulators[nextOut] != null ? accumulators[nextOut] : new float[dstWidth * channels];
            sink.row(nextOut, done);
            nextOut++;
        }
    }

    private static void horizontal(float[] in, float[] out, Weights[] weights, int channels) {
        for (int i = 0; i < weights.length; i++) {
            Weights w = weights[i];
            int base = w.first() * channels;
            float[] ws = w.weights();
            for (int c = 0; c < channels; c++) {
                float sum = 0f;
                for (int k = 0; k < ws.length; k++) {
                    sum += ws[k] * in[base + k * channels + c];
                }
                out[i * channels + c] = sum;
            }
        }
    }
}
