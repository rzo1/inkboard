package dev.inkboard.transit.model;

import java.util.regex.Pattern;

/**
 * Platform name normalization, used on both sides: by the provider parsers for what providers send and by
 * {@link DepartureFilter} for what the user configured ("Gleis 2" as shown on the VVS board matches "2").
 */
public final class Platforms {

    private static final Pattern PLATFORM_PREFIX = Pattern.compile(
            "(?i)^(gleis|gl\\.|bahnsteig|bussteig|bstg\\.|steig|platform|track|pos\\.)\\s*");

    private Platforms() {
    }

    /** Short platform name: "Gleis 2" → "2", "Bstg. A" → "A", "Hp2" stays "Hp2". Blank gives {@code null}. */
    public static String shortName(String platform) {
        if (platform == null || platform.isBlank()) {
            return null;
        }
        String s = platform.strip();
        String stripped = PLATFORM_PREFIX.matcher(s).replaceFirst("").strip();
        return stripped.isEmpty() ? s : stripped;
    }
}
