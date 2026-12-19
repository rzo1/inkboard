package dev.inkboard.core.status;

import java.util.Map;

/**
 * Model names for the device code the fetch script reports ({@code model}, from {@code /proc/usid}; the serial
 * itself is never sent). Codes from KOReader {@code frontend/device/kindle/device.lua} (see kindle/README.md
 * "Telemetry sources"); only the devices Inkboard targets are named, any other code is shown as is.
 */
public final class KindleModels {

    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("0G1", "Kindle Paperwhite 3"), Map.entry("0G2", "Kindle Paperwhite 3"),
            Map.entry("0G4", "Kindle Paperwhite 3"), Map.entry("0G5", "Kindle Paperwhite 3"),
            Map.entry("0G6", "Kindle Paperwhite 3"), Map.entry("0G7", "Kindle Paperwhite 3"),
            Map.entry("0KB", "Kindle Paperwhite 3"), Map.entry("0KC", "Kindle Paperwhite 3"),
            Map.entry("0KD", "Kindle Paperwhite 3"), Map.entry("0KE", "Kindle Paperwhite 3"),
            Map.entry("0KF", "Kindle Paperwhite 3"), Map.entry("0KG", "Kindle Paperwhite 3"),
            Map.entry("0LK", "Kindle Paperwhite 3"), Map.entry("0LL", "Kindle Paperwhite 3"));

    private KindleModels() {
    }

    /** The model name, or {@code null} for an unknown or missing code. */
    public static String name(String code) {
        return code == null ? null : NAMES.get(code.toUpperCase(java.util.Locale.ROOT));
    }
}
