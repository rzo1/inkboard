package dev.inkboard.photo.store;

import dev.inkboard.photo.PhotoModule;
import dev.inkboard.spi.settings.SettingsStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * The photo module's settings (edited in the web app, stored in the core's settings table): upload size limit and
 * the pixel limit of the decompression bomb guard.
 */
@ApplicationScoped
public class PhotoSettings {

    public static final int DEFAULT_MAX_UPLOAD_MB = 25;
    public static final int MIN_MAX_UPLOAD_MB = 1;
    public static final int MAX_MAX_UPLOAD_MB = 100;
    public static final int DEFAULT_MAX_MEGAPIXELS = 50;
    public static final int MIN_MAX_MEGAPIXELS = 1;
    public static final int MAX_MAX_MEGAPIXELS = 200;

    static final String KEY_UPLOAD = PhotoModule.ID + ".maxUploadMb";
    static final String KEY_PIXELS = PhotoModule.ID + ".maxMegapixels";

    /** The values. */
    public record Values(int maxUploadMb, int maxMegapixels) {

        public long maxUploadBytes() {
            return maxUploadMb * 1024L * 1024L;
        }

        public long maxPixels() {
            return maxMegapixels * 1_000_000L;
        }
    }

    @Inject
    private SettingsStore settings;

    public Values values() {
        return new Values(read(KEY_UPLOAD, DEFAULT_MAX_UPLOAD_MB, MIN_MAX_UPLOAD_MB, MAX_MAX_UPLOAD_MB),
                read(KEY_PIXELS, DEFAULT_MAX_MEGAPIXELS, MIN_MAX_MEGAPIXELS, MAX_MAX_MEGAPIXELS));
    }

    /** Values must be in range (checked by the caller). */
    public Values save(Values values) {
        settings.put(KEY_UPLOAD, String.valueOf(values.maxUploadMb()));
        settings.put(KEY_PIXELS, String.valueOf(values.maxMegapixels()));
        return values();
    }

    private int read(String key, int defaultValue, int min, int max) {
        try {
            int value = Integer.parseInt(settings.get(key, String.valueOf(defaultValue)).strip());
            return value < min || value > max ? defaultValue : value;
        } catch (RuntimeException e) {
            return defaultValue;
        }
    }
}
