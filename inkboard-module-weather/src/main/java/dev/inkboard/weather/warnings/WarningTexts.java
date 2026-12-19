package dev.inkboard.weather.warnings;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Display texts of a warning (pure logic): event name in the UI language, level text, period in the target's time
 * zone ("Di 14:00 – Mi 06:00") and the shortened instruction.
 */
public final class WarningTexts {

    /** The longest instruction the widget gets (it wraps and cuts further to its room). */
    static final int MAX_INSTRUCTION = 240;

    private static final Pattern ADVICE = Pattern.compile("(?i)handlungsempfehlungen?\\s*:\\s*");
    private static final Pattern PRELIMINARY_HAZARD = Pattern.compile("(?i).*\\bvor\\s+(.+)$");
    private static final Pattern PRELIMINARY_EVENT = Pattern.compile("(?i)VORABINFORMATION\\s+(.+)");
    private static final Pattern WITH = Pattern.compile("(?i)(.+?)\\s+mit\\s+(.+)");
    private static final Pattern LIST_SEPARATOR = Pattern.compile("(?i)\\s*,\\s*|\\s+und\\s+");
    /** Words that stay lower case in a German event name. */
    private static final java.util.Set<String> GERMAN_SMALL = java.util.Set.of("mit", "und", "oder", "vor", "in",
            "im", "bei", "über", "ueber", "unter", "bis", "von", "auf");

    private WarningTexts() {
    }

    /**
     * The event name: from the message catalog where DWD's event is known (German and English). An event of the form
     * "SCHWERES GEWITTER mit ORKANBÖEN, HEFTIGEM STARKREGEN und HAGEL" is composed from the catalog names of its
     * parts ("Severe thunderstorm with hurricane-force gusts, very heavy rain and hail"). Else DWD's German text with
     * German capitalization ({@link #germanCase}). For a preliminary information the hazard it announces
     * ("Orkanböen" from "VORABINFORMATION ORKANBÖEN", or from the headline "… vor ORKANBÖEN" of the generic
     * "VORABINFORMATION UNWETTER").
     */
    public static String event(Warning warning, Locale locale) {
        String event = eventText(warning);
        String key = catalogKey(event);
        if (key != null) {
            return WarningsMessages.get(locale, "event." + key);
        }
        String composed = composed(event, locale);
        return composed != null ? composed : germanCase(event);
    }

    /**
     * The short form of {@link #event} for tight places: of a composed event "SCHWERES GEWITTER mit ORKANBÖEN, …"
     * only the head "Schweres Gewitter" / "Severe thunderstorm"; any other event unchanged.
     */
    public static String headEvent(Warning warning, Locale locale) {
        String event = eventText(warning);
        Matcher matcher = WITH.matcher(event.strip());
        if (catalogKey(event) == null && matcher.matches()) {
            String head = matcher.group(1).strip();
            String key = catalogKey(head);
            return key != null ? WarningsMessages.get(locale, "event." + key) : germanCase(head);
        }
        return event(warning, locale);
    }

    /**
     * The hazard of a warning as a key for deduplication: the catalog key of {@link #event} if known, else the
     * normalized text. For a preliminary information the hazard named in the event or headline.
     */
    public static String hazardKey(Warning warning) {
        String event = eventText(warning);
        String key = catalogKey(event);
        return key != null ? key : normalize(event);
    }

    /**
     * DWD's event; for a preliminary information the hazard after "VORABINFORMATION" in the event (DWD's official
     * events, e.g. "VORABINFORMATION SCHWERES GEWITTER"), or for the generic "VORABINFORMATION UNWETTER" the hazard
     * after "vor" in the headline.
     */
    private static String eventText(Warning warning) {
        if (warning.kind() == WarningKind.PRELIMINARY) {
            Matcher named = PRELIMINARY_EVENT.matcher(warning.event().strip());
            if (named.matches() && !"UNWETTER".equals(normalize(named.group(1)))) {
                return named.group(1).strip();
            }
            Matcher matcher = PRELIMINARY_HAZARD.matcher(warning.headline());
            if (matcher.matches()) {
                return matcher.group(1).strip();
            }
        }
        return warning.event();
    }

    /**
     * "X mit A, B und C" from the catalog names of X, A, B and C (the parts after "mit" in the dative, see
     * {@link #catalogKey}); {@code null} if the event has no "mit" or a part is unknown. German keeps DWD's own
     * wording with German capitalization; English joins the catalog names ("X with a, b and c").
     */
    static String composed(String event, Locale locale) {
        Matcher matcher = WITH.matcher(event.strip());
        if (!matcher.matches()) {
            return null;
        }
        String headKey = catalogKey(matcher.group(1));
        if (headKey == null) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String part : LIST_SEPARATOR.split(matcher.group(2).strip())) {
            String partKey = catalogKey(part);
            if (partKey == null) {
                return null;
            }
            parts.add(partKey);
        }
        if (!english(locale)) {
            return germanCase(event);
        }
        StringBuilder text = new StringBuilder(WarningsMessages.get(locale, "event." + headKey))
                .append(' ').append(WarningsMessages.get(locale, "with")).append(' ');
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                text.append(i == parts.size() - 1 ? " " + WarningsMessages.get(locale, "and") + " " : ", ");
            }
            text.append(lowerFirst(WarningsMessages.get(locale, "event." + parts.get(i))));
        }
        return text.toString();
    }

    private static boolean english(Locale locale) {
        return locale != null && "en".equals(locale.getLanguage());
    }

    private static String lowerFirst(String text) {
        if (text.isEmpty() || (text.length() > 1 && Character.isUpperCase(text.charAt(1)))) {
            return text; // keep abbreviations such as "UV index"
        }
        return Character.toLowerCase(text.charAt(0)) + text.substring(1);
    }

    /**
     * The catalog key of an event text, or {@code null}. DWD names the hazard of a preliminary information in the
     * dative ("vor SCHWEREM GEWITTER", "vor HEFTIGEM STARKREGEN", "vor ORKANARTIGEN BÖEN"); the catalog has the
     * nominative. Every word but the last (the noun) may be an adjective: -EM is tried as -ES/-ER, -EN as -E/-ER/-ES,
     * plus the unchanged word (adverbs such as "EXTREM"). The first candidate in the catalog wins.
     */
    static String catalogKey(String event) {
        String normalized = normalize(event);
        if (normalized.isEmpty()) {
            return null;
        }
        if (WarningsMessages.contains("event." + normalized)) {
            return normalized;
        }
        String[] words = normalized.split("_");
        if (words.length < 2 || words.length > 5) {
            return null;
        }
        List<String> candidates = List.of("");
        for (int i = 0; i < words.length; i++) {
            List<String> forms = i == words.length - 1 ? List.of(words[i]) : nominatives(words[i]);
            List<String> next = new ArrayList<>();
            for (String prefix : candidates) {
                for (String form : forms) {
                    next.add(prefix.isEmpty() ? form : prefix + "_" + form);
                }
            }
            candidates = next;
        }
        for (String candidate : candidates) {
            if (WarningsMessages.contains("event." + candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static List<String> nominatives(String word) {
        String stem = word.length() > 3 ? word.substring(0, word.length() - 2) : null;
        if (stem != null && word.endsWith("EM")) {
            return List.of(stem + "ES", stem + "ER", word);
        }
        if (stem != null && word.endsWith("EN")) {
            return List.of(stem + "E", stem + "ER", stem + "ES", word);
        }
        return List.of(word);
    }

    /** "Unwetterwarnung" / "Severe weather warning"; the kind's name for preliminary, heat and UV. */
    public static String level(Warning warning, Locale locale) {
        if (warning.kind() != WarningKind.WARNING) {
            return WarningsMessages.get(locale, "kind." + warning.kind().name());
        }
        return WarningsMessages.get(locale, "level." + warning.level());
    }

    /**
     * "Di 14:00 – Mi 06:00", on one day "Di 14:00 – 18:00", without an end "ab Di 14:00" (English: "Tue 14:00 –
     * Wed 06:00", "from Tue 14:00"), in {@code zone}. When the UTC offset at the end differs from the one at the
     * start (the period spans a DST change), both times carry the zone abbreviation, so a warning in the repeated
     * hour reads "So 02:30 MESZ – 02:30 MEZ" and not like an empty "So 02:30 – 02:30".
     */
    public static String period(Warning warning, ZoneId zone, Locale locale) {
        ZonedDateTime start = warning.onset().atZone(zone);
        String from = weekday(start, locale) + " " + hhmm(start);
        if (warning.expires() == null) {
            return WarningsMessages.get(locale, "from", from);
        }
        ZonedDateTime end = warning.expires().atZone(zone);
        String to = end.toLocalDate().equals(start.toLocalDate()) ? hhmm(end) : weekday(end, locale) + " " + hhmm(end);
        if (!end.getOffset().equals(start.getOffset())) {
            from += " " + zoneName(start, locale);
            to += " " + zoneName(end, locale);
        }
        return from + " – " + to;
    }

    /**
     * DWD's advice part of the instruction (after "Handlungsempfehlungen:"), else the whole instruction, at most
     * {@value #MAX_INSTRUCTION} characters (cut at a word, with "…"). Empty if there is none.
     */
    public static String shortInstruction(Warning warning) {
        String text = warning.instruction();
        Matcher matcher = ADVICE.matcher(text);
        if (matcher.find()) {
            text = text.substring(matcher.end());
        }
        text = text.strip();
        if (text.length() <= MAX_INSTRUCTION) {
            return text;
        }
        int cut = text.lastIndexOf(' ', MAX_INSTRUCTION - 1);
        return text.substring(0, cut > MAX_INSTRUCTION / 2 ? cut : MAX_INSTRUCTION - 1).strip() + "…";
    }

    /** Catalog key part of an event: capitals, umlauts as AE/OE/UE, ß as SS, everything else as single "_". */
    static String normalize(String event) {
        String upper = event.strip().toUpperCase(Locale.GERMAN)
                .replace("Ä", "AE").replace("Ö", "OE").replace("Ü", "UE").replace("ß", "SS").replace("ẞ", "SS");
        return upper.replaceAll("[^A-Z0-9]+", "_").replaceAll("^_|_$", "");
    }

    /**
     * DWD's capitals in German orthography, the fallback for unknown events: "SCHWERES GEWITTER mit HEFTIGEM
     * STARKREGEN und HAGEL" to "Schweres Gewitter mit heftigem Starkregen und Hagel". DWD's event names are noun
     * phrases joined by "mit", "und", "," and "/": the last word of each phrase is the noun (capitalized), the words
     * before it are adjectives or adverbs (lower case), the first word of the whole name is capitalized; joining
     * words ("mit", "und", …) stay lower case. A word before "/" counts as a noun (a lower-case noun is the worse
     * error). In a hyphenated noun parts of two letters or fewer keep DWD's capitals ("UV-INDEX" to "UV-Index").
     */
    static String germanCase(String text) {
        String[] tokens = text.strip().split("\\s+");
        if (tokens.length == 0 || tokens[0].isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            String lower = token.toLowerCase(Locale.GERMAN);
            String word = lower.replaceAll("[,]+$", "");
            boolean small = GERMAN_SMALL.contains(word) || "/".equals(word);
            boolean endsPhrase = token.endsWith(",") || i == tokens.length - 1 || "/".equals(tokens[i + 1])
                    || GERMAN_SMALL.contains(tokens[i + 1].toLowerCase(Locale.GERMAN));
            String cased;
            if (small) {
                cased = lower;
            } else if (endsPhrase) {
                cased = capitalizeNoun(token);
            } else {
                cased = lower;
            }
            if (i == 0 && !small) {
                cased = upperFirst(cased);
            }
            if (i > 0) {
                out.append(' ');
            }
            out.append(cased);
        }
        return out.toString();
    }

    /** "ORKANBÖEN" to "Orkanböen", "UV-INDEX" to "UV-Index" (short parts are abbreviations and keep their case). */
    private static String capitalizeNoun(String token) {
        String[] parts = token.split("-", -1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                out.append('-');
            }
            String part = parts[i];
            out.append(part.length() <= 2 ? part : upperFirst(part.toLowerCase(Locale.GERMAN)));
        }
        return out.toString();
    }

    private static String upperFirst(String text) {
        if (text.isEmpty()) {
            return text;
        }
        int first = text.codePointAt(0);
        return new StringBuilder().appendCodePoint(Character.toUpperCase(first))
                .append(text.substring(Character.charCount(first))).toString();
    }

    private static String weekday(ZonedDateTime time, Locale locale) {
        boolean english = english(locale);
        String name = time.getDayOfWeek().getDisplayName(TextStyle.SHORT, english ? Locale.ENGLISH : Locale.GERMAN);
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }

    /** "MESZ" / "MEZ" (German), "CEST" / "CET" (English): the zone's short name at that instant. */
    private static String zoneName(ZonedDateTime time, Locale locale) {
        return DateTimeFormatter.ofPattern("z", english(locale) ? Locale.ENGLISH : Locale.GERMAN).format(time);
    }

    private static String hhmm(ZonedDateTime time) {
        return String.format(Locale.ROOT, "%02d:%02d", time.getHour(), time.getMinute());
    }
}
