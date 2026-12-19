package dev.inkboard.spi.person;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * How a person is marked on a grayscale display: a badge (circle, square or diamond) with the person's
 * short label, in one gray tone and one fill style. Rendered by {@code PersonMarkers} in the SPI.
 *
 * <p><b>A fixed set of markers.</b> Two neighbouring gray levels cannot be told apart on an e-ink panel,
 * and thin patterns (stripes, dots) lose their tone at the small sizes widgets draw badges at (22 px).
 * So every style allows only a few tones ({@link Style#tones()}), chosen so that <b>every two markers of
 * the set differ visibly</b> at 22 px (proven by a render test). There are {@value #COUNT} markers; two
 * persons may not share one ({@link #distinctFrom} is simply "not the same marker", and the core backs
 * it with a unique constraint).
 *
 * @param tone  0 (black) .. 15 (white), the gray level on a 16-level display; one of {@code style.tones()}
 * @param style fill style of the badge
 */
public record PersonMarker(int tone, Style style) {

    /** Number of tones; tone {@code t} has the brightness {@code t / 15}. */
    public static final int TONES = 16;
    /** Number of markers in the set (all styles x their tones). */
    public static final int COUNT = 33;

    /** Fill style and shape of the badge, with the tones it allows. */
    public enum Style {
        /** Circle filled with the tone, framed in black; the label in black or white, whichever contrasts. */
        SOLID(0, 3, 6, 9, 12, 15),
        /** Circle, white inside, a thick ring in the tone. */
        OUTLINE(0, 3, 6, 9),
        /** Square filled with the tone, framed in black. */
        SQUARE(0, 3, 6, 9, 12),
        /** Diamond (square on its corner) filled with the tone, framed in black. */
        DIAMOND(0, 3, 6, 9, 12),
        /** Circle, left half filled with the tone, right half white; the label has a white halo. */
        HALF(0, 3, 6, 9, 12),
        /** Square, white inside, a thick frame in the tone. */
        SQUARE_RING(0, 3, 6, 9),
        /** Circle, ring of diagonal stripes in the tone on white (thin pattern: only far-apart tones). */
        STRIPED(0, 6),
        /** Circle, ring of dots in the tone on white (thin pattern: only far-apart tones). */
        DOTTED(0, 6);

        private final int[] tones;

        Style(int... tones) {
            this.tones = tones;
        }

        /** The tones this style allows, in suggestion order of the darker-first sequence. */
        public int[] tones() {
            return tones.clone();
        }

        public boolean allows(int tone) {
            return Arrays.stream(tones).anyMatch(t -> t == tone);
        }

        /** Wire name: {@code solid | outline | square | diamond | half | square-ring | striped | dotted}. */
        public String wireName() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        public static Optional<Style> parse(String text) {
            if (text == null) {
                return Optional.empty();
            }
            for (Style style : values()) {
                if (style.wireName().equals(text)) {
                    return Optional.of(style);
                }
            }
            return Optional.empty();
        }
    }

    public PersonMarker {
        Objects.requireNonNull(style, "style");
        if (tone < 0 || tone >= TONES) {
            throw new IllegalArgumentException("Tone must be 0.." + (TONES - 1) + ": " + tone);
        }
    }

    /** What is wrong with a marker on its own (English), or empty if it is one of the set. */
    public static Optional<String> problem(int tone, Style style) {
        if (tone < 0 || tone >= TONES) {
            return Optional.of("tone must be between 0 and " + (TONES - 1));
        }
        if (!style.allows(tone)) {
            return Optional.of("style " + style.wireName() + " allows the tones "
                    + Arrays.stream(style.tones).mapToObj(Integer::toString).collect(Collectors.joining(", ")));
        }
        return Optional.empty();
    }

    /** True if both markers can be told apart on a 16-gray display: they are not the same marker of the set. */
    public boolean distinctFrom(PersonMarker other) {
        return style != other.style || tone != other.tone;
    }

    /** Brightness of the tone, 0.0 (black) .. 1.0 (white). */
    public double brightness() {
        return tone / (double) (TONES - 1);
    }

    /**
     * A marker that is distinct from all {@code taken} ones: the first free one of a fixed sequence
     * (solid circles first, then the other shapes, the thin patterns last), so suggestions are deterministic.
     *
     * @return empty if every marker is taken
     */
    public static Optional<PersonMarker> suggest(Collection<PersonMarker> taken) {
        for (PersonMarker candidate : all()) {
            if (taken.stream().allMatch(candidate::distinctFrom)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /** All {@value #COUNT} markers in suggestion order. */
    public static List<PersonMarker> all() {
        List<PersonMarker> list = new ArrayList<>();
        for (int tone : new int[] {3, 9, 0, 6, 12, 15}) {
            list.add(new PersonMarker(tone, Style.SOLID));
        }
        for (Style style : List.of(Style.OUTLINE, Style.SQUARE, Style.DIAMOND, Style.HALF, Style.SQUARE_RING,
                Style.STRIPED, Style.DOTTED)) {
            for (int tone : style.tones) {
                list.add(new PersonMarker(tone, style));
            }
        }
        return List.copyOf(list);
    }
}
