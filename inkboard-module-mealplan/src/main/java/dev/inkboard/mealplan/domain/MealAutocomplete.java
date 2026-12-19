package dev.inkboard.mealplan.domain;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Autocomplete index over past meals. Immutable and thread-safe once built.
 *
 * <p>Texts are grouped by {@link TextNormalizer#normalize normalized key}, i.e. case, umlaut spelling
 * and whitespace do not matter. Each group shows one spelling (NFC): the most recently used one; on the
 * same last date the more frequent spelling; then the one with more non-ASCII letters (so "Käse" wins
 * over "kaese"); then the lexicographically greater one. The result never depends on the input order.
 *
 * <p>Ranking: match class first ({@code 0} the whole text starts with the query, {@code 1} a later word
 * starts with it (after a space, hyphen, comma, ...), {@code 2} it occurs anywhere), then frequency (descending), then last use
 * (descending), then the text. An empty query returns the most frequent meals.
 *
 * <p>Cost: building is O(n) in the number of usages plus one sort of the distinct meals; a query is
 * one linear scan over the distinct meals in pre-sorted order that stops as soon as {@code limit}
 * prefix matches are found. No per-query sorting.
 */
public final class MealAutocomplete {

    public static final int MAX_LIMIT = 50;
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");

    private record Candidate(String key, String text, int count, LocalDate lastUsed) {
        MealSuggestion toSuggestion() {
            return new MealSuggestion(text, count, lastUsed);
        }
    }

    private static final class Accumulator {
        int count;
        LocalDate lastUsed;
        final Map<String, Spelling> spellings = new HashMap<>(2);
    }

    private static final class Spelling {
        final String text;
        final int nonAsciiLetters;
        int count;
        LocalDate lastUsed;

        Spelling(String text) {
            this.text = text;
            this.nonAsciiLetters = (int) text.codePoints().filter(cp -> cp > 0x7F && Character.isLetter(cp)).count();
        }
    }

    /** Best spelling first: most recent, most frequent, most non-ASCII letters, lexicographically greatest. */
    private static final Comparator<Spelling> PREFERRED_SPELLING = Comparator
            .comparing((Spelling sp) -> sp.lastUsed, Comparator.reverseOrder())
            .thenComparing(sp -> sp.count, Comparator.reverseOrder())
            .thenComparing(sp -> sp.nonAsciiLetters, Comparator.reverseOrder())
            .thenComparing(sp -> sp.text, Comparator.reverseOrder());

    private static final Comparator<Candidate> POPULARITY = Comparator
            .comparingInt(Candidate::count).reversed()
            .thenComparing(Candidate::lastUsed, Comparator.reverseOrder())
            .thenComparing(Candidate::key)
            .thenComparing(Candidate::text);

    /** Distinct meals, sorted by popularity (frequency, recency). */
    private final List<Candidate> candidates;

    private MealAutocomplete(List<Candidate> candidates) {
        this.candidates = candidates;
    }

    public static MealAutocomplete build(Collection<MealUsage> usages) {
        Map<String, Accumulator> groups = new HashMap<>();
        for (MealUsage usage : usages) {
            String display = Normalizer.normalize(WHITESPACE.matcher(usage.text()).replaceAll(" ").strip(),
                    Normalizer.Form.NFC);
            String key = TextNormalizer.normalize(display);
            if (key.isEmpty()) {
                continue;
            }
            Accumulator acc = groups.computeIfAbsent(key, k -> new Accumulator());
            acc.count++;
            if (acc.lastUsed == null || usage.date().isAfter(acc.lastUsed)) {
                acc.lastUsed = usage.date();
            }
            Spelling sp = acc.spellings.computeIfAbsent(display, Spelling::new);
            sp.count++;
            if (sp.lastUsed == null || usage.date().isAfter(sp.lastUsed)) {
                sp.lastUsed = usage.date();
            }
        }
        List<Candidate> list = new ArrayList<>(groups.size());
        groups.forEach((key, acc) -> list.add(new Candidate(key,
                acc.spellings.values().stream().min(PREFERRED_SPELLING).orElseThrow().text, acc.count, acc.lastUsed)));
        list.sort(POPULARITY);
        return new MealAutocomplete(List.copyOf(list));
    }

    /** Number of distinct meals in the index. */
    public int size() {
        return candidates.size();
    }

    /**
     * @param query what the user typed so far (any case, umlauts or their spelled-out form)
     * @param limit maximum number of suggestions, capped at {@value #MAX_LIMIT}; {@code <= 0} gives none
     */
    public List<MealSuggestion> suggest(String query, int limit) {
        int max = Math.min(limit, MAX_LIMIT);
        if (max <= 0) {
            return List.of();
        }
        String q = TextNormalizer.normalize(query);
        if (q.isEmpty()) {
            return candidates.stream().limit(max).map(Candidate::toSuggestion).toList();
        }
        List<Candidate> prefix = new ArrayList<>(max);
        List<Candidate> word = new ArrayList<>(max);
        List<Candidate> inner = new ArrayList<>(max);
        for (Candidate c : candidates) {
            int idx = c.key.indexOf(q);
            if (idx < 0) {
                continue;
            }
            if (idx == 0) {
                prefix.add(c);
                if (prefix.size() == max) {
                    break; // later candidates cannot outrank a full list of prefix matches
                }
            } else if (startsAWord(c.key, q, idx)) {
                if (word.size() < max) {
                    word.add(c);
                }
            } else if (inner.size() < max) {
                inner.add(c);
            }
        }
        List<MealSuggestion> result = new ArrayList<>(max);
        for (List<Candidate> bucket : List.of(prefix, word, inner)) {
            for (Candidate c : bucket) {
                if (result.size() == max) {
                    return result;
                }
                result.add(c.toSuggestion());
            }
        }
        return result;
    }

    /** Whether some occurrence of {@code q} (first one at {@code idx > 0}) follows a non-alphanumeric. */
    private static boolean startsAWord(String key, String q, int idx) {
        for (int i = idx; i > 0; i = key.indexOf(q, i + 1)) {
            if (!Character.isLetterOrDigit(key.charAt(i - 1))) {
                return true;
            }
        }
        return false;
    }
}
