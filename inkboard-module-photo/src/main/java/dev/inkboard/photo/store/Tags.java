package dev.inkboard.photo.store;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Tags of photos: lower case (root locale), NFC, letters, digits, space, {@code -} and {@code _};
 * 1..{@value #MAX_LENGTH} characters, at most {@value #MAX_TAGS} per photo (the same rules as message tags).
 */
public final class Tags {

    public static final int MAX_TAGS = 10;
    public static final int MAX_LENGTH = 30;

    private static final Pattern VALID = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M} _-]*");

    private Tags() {
    }

    /** @throws IllegalArgumentException with a message for the API */
    public static List<String> normalize(List<String> tags) {
        if (tags.size() > MAX_TAGS) {
            throw new IllegalArgumentException("at most " + MAX_TAGS + " tags");
        }
        Set<String> result = new LinkedHashSet<>();
        for (String tag : tags) {
            String normalized = Normalizer.normalize(tag.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                    .replaceAll("\\s+", " ");
            if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length()) > MAX_LENGTH
                    || !VALID.matcher(normalized).matches()) {
                throw new IllegalArgumentException("each tag must be 1.." + MAX_LENGTH
                        + " letters, digits, spaces, - or _");
            }
            result.add(normalized);
        }
        return List.copyOf(result);
    }

    /** Storage form: comma separated. */
    public static String join(List<String> tags) {
        return String.join(",", tags);
    }

    public static List<String> split(String stored) {
        List<String> tags = new ArrayList<>();
        if (stored != null && !stored.isBlank()) {
            for (String tag : stored.split(",")) {
                if (!tag.isBlank()) {
                    tags.add(tag);
                }
            }
        }
        return List.copyOf(tags);
    }
}
