package dev.inkboard.spi.render;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Hyphenation with Frank Liang's algorithm and the TeX hyphenation patterns of the hyph-utf8 project, both
 * MIT-licensed and shipped unchanged with their licence headers: German in reformed spelling ({@code hyph-de-1996.tex},
 * Deutschsprachige Trennmustermannschaft) and British English ({@code hyph-en-gb.tex}, Wujastyk/Toal, plus its
 * exception list). No dictionary: the patterns encode where words may be broken ("Jah-res-haupt-ver-samm-lung",
 * "Weih-nachts-markt"), so a narrow column never shows "Ja-" / "hres…".
 *
 * <p>{@link #points} only looks at runs of letters; digits, punctuation and symbols are never broken here (the
 * caller handles existing hyphens and slashes). At least {@link #LEFT_MIN} letters stay before and {@link #RIGHT_MIN}
 * after every point. Thread-safe; the patterns are loaded once per language on first use.
 */
public final class Hyphenator {

    /** Fewest letters before a break. */
    public static final int LEFT_MIN = 2;
    /** Fewest letters after a break. */
    public static final int RIGHT_MIN = 3;
    /**
     * Longest word (letters of a run here, grapheme clusters in the wrappers) that is hyphenated with the patterns;
     * longer ones are no words but codes, URLs or pasted garbage and break between clusters. Keeps the cost of
     * {@link #points} and of the wrappers' break search bounded for a 2000-letter "word".
     */
    public static final int MAX_WORD_LENGTH = 64;

    private static final String BASE = "/dev/inkboard/spi/hyphenation/";

    private final Map<String, byte[]> patterns;
    private final Map<String, int[]> exceptions;
    private final int maxPatternLength;

    private Hyphenator(Map<String, byte[]> patterns, Map<String, int[]> exceptions) {
        this.patterns = patterns;
        this.exceptions = exceptions;
        this.maxPatternLength = patterns.keySet().stream().mapToInt(String::length).max().orElse(0);
    }

    private static final class German {
        static final Hyphenator INSTANCE = load("hyph-de-1996.tex");
    }

    private static final class English {
        static final Hyphenator INSTANCE = load("hyph-en-gb.tex");
    }

    /** German (reformed spelling) patterns. */
    public static Hyphenator german() {
        return German.INSTANCE;
    }

    /** British English patterns. */
    public static Hyphenator english() {
        return English.INSTANCE;
    }

    /** The patterns for a locale: English for {@code en}, German for everything else (the default language). */
    public static Hyphenator forLocale(Locale locale) {
        return locale != null && "en".equals(locale.getLanguage()) ? english() : german();
    }

    /**
     * The char offsets {@code p} (ascending, {@code 0 < p < word.length()}) at which {@code word} may be broken with
     * an added hyphen: {@code word.substring(0, p) + "-"} ends the line, {@code word.substring(p)} starts the next.
     * Only inside runs of letters, with {@link #LEFT_MIN} / {@link #RIGHT_MIN} letters on either side.
     */
    public int[] points(String word) {
        List<Integer> result = new ArrayList<>();
        int i = 0;
        int n = word.length();
        while (i < n) {
            if (!isLetter(word.charAt(i))) {
                i++;
                continue;
            }
            int start = i;
            while (i < n && isLetter(word.charAt(i))) {
                i++;
            }
            // a run directly followed by a combining mark or a surrogate is not plain text: leave it alone
            if (i < n && (Character.isSurrogate(word.charAt(i))
                    || Character.getType(word.charAt(i)) == Character.NON_SPACING_MARK)) {
                continue;
            }
            for (int p : runPoints(word.substring(start, i))) {
                result.add(start + p);
            }
        }
        return result.stream().mapToInt(Integer::intValue).toArray();
    }

    private static boolean isLetter(char c) {
        return !Character.isSurrogate(c) && Character.isLetter(c);
    }

    /** Break offsets inside one run of letters. */
    private int[] runPoints(String run) {
        int n = run.length();
        if (n < LEFT_MIN + RIGHT_MIN || n > MAX_WORD_LENGTH) {
            return new int[0];
        }
        char[] lower = new char[n];
        for (int k = 0; k < n; k++) {
            lower[k] = Character.toLowerCase(run.charAt(k)); // char-wise: same length as the run
        }
        String key = new String(lower);
        int[] exception = exceptions.get(key);
        if (exception != null) {
            return filter(exception, n);
        }
        String dotted = "." + key + ".";
        int length = dotted.length();
        byte[] values = new byte[length + 1];
        for (int i = 0; i < length; i++) {
            int end = Math.min(length, i + maxPatternLength);
            for (int j = i + 1; j <= end; j++) {
                byte[] pattern = patterns.get(dotted.substring(i, j));
                if (pattern != null) {
                    for (int k = 0; k < pattern.length; k++) {
                        if (pattern[k] > values[i + k]) {
                            values[i + k] = pattern[k];
                        }
                    }
                }
            }
        }
        List<Integer> points = new ArrayList<>();
        // values[p + 1] sits between run[p - 1] and run[p] (the leading dot shifts by one)
        for (int p = LEFT_MIN; p <= n - RIGHT_MIN; p++) {
            if ((values[p + 1] & 1) == 1) {
                points.add(p);
            }
        }
        return points.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int[] filter(int[] points, int n) {
        return java.util.Arrays.stream(points).filter(p -> p >= LEFT_MIN && p <= n - RIGHT_MIN).toArray();
    }

    // ---- loading ------------------------------------------------------------------------------

    private static Hyphenator load(String file) {
        String text;
        try (InputStream in = Hyphenator.class.getResourceAsStream(BASE + file)) {
            if (in == null) {
                throw new IllegalStateException("hyphenation patterns missing: " + file);
            }
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Map<String, byte[]> patterns = new HashMap<>();
        Map<String, int[]> exceptions = new HashMap<>();
        for (String token : block(text, "\\patterns{")) {
            StringBuilder letters = new StringBuilder();
            List<Byte> digits = new ArrayList<>();
            byte pending = 0;
            for (int i = 0; i < token.length(); i++) {
                char c = token.charAt(i);
                if (c >= '0' && c <= '9') {
                    pending = (byte) (c - '0');
                } else {
                    digits.add(pending);
                    pending = 0;
                    letters.append(c);
                }
            }
            digits.add(pending);
            byte[] values = new byte[digits.size()];
            for (int i = 0; i < values.length; i++) {
                values[i] = digits.get(i);
            }
            patterns.put(letters.toString(), values);
        }
        for (String token : block(text, "\\hyphenation{")) {
            StringBuilder word = new StringBuilder();
            List<Integer> points = new ArrayList<>();
            for (int i = 0; i < token.length(); i++) {
                char c = token.charAt(i);
                if (c == '-') {
                    points.add(word.length());
                } else {
                    word.append(Character.toLowerCase(c));
                }
            }
            exceptions.put(word.toString(), points.stream().mapToInt(Integer::intValue).toArray());
        }
        return new Hyphenator(Map.copyOf(patterns), Map.copyOf(exceptions));
    }

    /** The whitespace-separated tokens of a TeX block {@code \name{ ... }}, without {@code %} comments. */
    private static List<String> block(String text, String opening) {
        List<String> tokens = new ArrayList<>();
        int start = text.indexOf(opening);
        if (start < 0) {
            return tokens;
        }
        boolean done = false;
        for (String line : text.substring(start + opening.length()).split("\n")) {
            int comment = line.indexOf('%');
            if (comment >= 0) {
                line = line.substring(0, comment);
            }
            int close = line.indexOf('}');
            if (close >= 0) {
                line = line.substring(0, close);
                done = true;
            }
            for (String token : line.strip().split("\\s+")) {
                if (!token.isEmpty()) {
                    tokens.add(token);
                }
            }
            if (done) {
                break;
            }
        }
        return tokens;
    }
}
