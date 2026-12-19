package dev.inkboard.transit.provider;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/** Small text helpers shared by the provider parsers. */
public final class ProviderText {

    private static final Pattern TAGS = Pattern.compile("<[^>]*>");
    private static final Pattern BLOCK_TAGS = Pattern.compile("(?i)<\\s*(br|/p|/div|/li)\\s*/?>");

    private ProviderText() {
    }

    /** Removes HTML tags, decodes the common entities and collapses whitespace. {@code null} stays {@code null}. */
    public static String stripHtml(String html) {
        if (html == null) {
            return null;
        }
        String s = BLOCK_TAGS.matcher(html).replaceAll(" ");
        s = TAGS.matcher(s).replaceAll("");
        s = decodeEntities(s);
        s = s.replaceAll("[\\s\\u00A0]+", " ").strip();
        return s.isEmpty() ? null : s;
    }

    /** Numeric entities and the named ones that occur in German service texts; {@code &amp;} last. */
    static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        String t = NUMERIC_ENTITY.matcher(s).replaceAll(m -> {
            String num = m.group(1);
            try {
                int cp = num.startsWith("x") || num.startsWith("X")
                        ? Integer.parseInt(num.substring(1), 16) : Integer.parseInt(num);
                if (cp == '&') {
                    return "&amp;";
                }
                return Character.isValidCodePoint(cp) && cp != 0
                        ? java.util.regex.Matcher.quoteReplacement(Character.toString(cp)) : "";
            } catch (NumberFormatException e) {
                return "";
            }
        });
        for (String[] e : NAMED_ENTITIES) {
            t = t.replace(e[0], e[1]);
        }
        return t.replace("&amp;", "&");
    }

    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#([xX]?[0-9a-fA-F]{1,6});");
    private static final String[][] NAMED_ENTITIES = {
            {"&nbsp;", " "}, {"&lt;", "<"}, {"&gt;", ">"}, {"&quot;", "\""}, {"&apos;", "'"},
            {"&auml;", "ä"}, {"&ouml;", "ö"}, {"&uuml;", "ü"}, {"&Auml;", "Ä"}, {"&Ouml;", "Ö"},
            {"&Uuml;", "Ü"}, {"&szlig;", "ß"}, {"&euro;", "€"}, {"&ndash;", "–"}, {"&mdash;", "—"},
            {"&bdquo;", "„"}, {"&ldquo;", "“"}, {"&rdquo;", "”"}, {"&hellip;", "…"}};

    /**
     * Short platform name: "Gleis 2" → "2", "Bstg. A" → "A", "Hp2" stays "Hp2". Blank gives {@code null}.
     */
    public static String shortPlatform(String platform) {
        return dev.inkboard.transit.model.Platforms.shortName(platform);
    }

    /**
     * Parses an ISO-8601 time: with {@code Z} or offset as given, without offset in {@code fallbackZone}.
     * Returns {@code null} for {@code null} or unparseable input.
     */
    public static Instant parseTime(String text, ZoneId fallbackZone) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String s = text.strip();
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException ignored) {
            // try the other forms
        }
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException ignored) {
            // try local time
        }
        try {
            return LocalDateTime.parse(s).atZone(fallbackZone).toInstant();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
