package dev.inkboard.mealplan.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MealAutocompleteTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 1);

    private static MealUsage use(String text, int daysAgo) {
        return new MealUsage(text, D.minusDays(daysAgo));
    }

    private static List<String> texts(List<MealSuggestion> suggestions) {
        return suggestions.stream().map(MealSuggestion::text).toList();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Käsespätzle|kaesespaetzle",
            "KÄSESPÄTZLE|kaesespaetzle",
            "Kaesespaetzle|kaesespaetzle",
            "Soße|sosse",
            "Crème brûlée|creme brulee",
            "Öl-Spätzle|oel-spaetzle",
    })
    void normalizesCaseUmlautsDiacriticsAndWhitespace(String in, String expected) {
        assertThat(TextNormalizer.normalize(in)).isEqualTo(expected);
    }

    @Test
    void normalizesDecomposedUmlautsLikeComposedOnes() {
        assertThat(TextNormalizer.normalize("Käse")).isEqualTo("kaese");
        assertThat(TextNormalizer.normalize(null)).isEmpty();
        assertThat(TextNormalizer.normalize("  Grüner \t Salat \n")).isEqualTo("gruener salat");
        assertThat(TextNormalizer.normalize("Grüner\u00a0Salat")).isEqualTo("gruener salat");
    }

    @Test
    void prefixMatchesComeBeforeMoreFrequentWordAndInnerMatches() {
        MealAutocomplete index = MealAutocomplete.build(List.of(
                use("Spätzle", 30),
                use("Käsespätzle", 1), use("Käsespätzle", 2), use("Käsespätzle", 3),
                use("Linsen mit Spätzle", 1), use("Linsen mit Spätzle", 2),
                use("Pizza", 1)));

        assertThat(texts(index.suggest("spä", 10)))
                .containsExactly("Spätzle", "Linsen mit Spätzle", "Käsespätzle");
        assertThat(texts(index.suggest("spae", 10)))
                .containsExactly("Spätzle", "Linsen mit Spätzle", "Käsespätzle");
    }

    @Test
    void wordStartsAfterHyphensCountAsWordMatches() {
        MealAutocomplete index = MealAutocomplete.build(List.of(
                use("Spaghetti-Bolognese", 1), use("Ofenbolognese", 1), use("Ofenbolognese", 2)));
        assertThat(texts(index.suggest("bolo", 5))).containsExactly("Spaghetti-Bolognese", "Ofenbolognese");
    }

    @Test
    void withinTheSameMatchClassFrequencyWinsThenRecency() {
        MealAutocomplete index = MealAutocomplete.build(List.of(
                use("Pizza Margherita", 50), use("Pizza Margherita", 40),
                use("Pizza Salami", 10),
                use("Pizza Hawaii", 2),
                use("Pizza Funghi", 1), use("Pizza Funghi", 60)));

        assertThat(index.suggest("pizza", 10))
                .extracting(MealSuggestion::text, MealSuggestion::count)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Pizza Funghi", 2),     // 2x, last used 1 day ago
                        org.assertj.core.groups.Tuple.tuple("Pizza Margherita", 2), // 2x, last used 40 days ago
                        org.assertj.core.groups.Tuple.tuple("Pizza Hawaii", 1),
                        org.assertj.core.groups.Tuple.tuple("Pizza Salami", 1));
    }

    @Test
    void deduplicatesCaseAndUmlautSpellingsKeepingTheMostRecentSpelling() {
        MealAutocomplete index = MealAutocomplete.build(List.of(
                use("kaesespaetzle", 20),
                use("KÄSESPÄTZLE", 10),
                use("Käsespätzle ", 3),
                use("käsespätzle", 7)));

        assertThat(index.size()).isEqualTo(1);
        MealSuggestion s = index.suggest("Käse", 5).getFirst();
        assertThat(s.text()).isEqualTo("Käsespätzle");
        assertThat(s.count()).isEqualTo(4);
        assertThat(s.lastUsed()).isEqualTo(D.minusDays(3));
    }

    @Test
    void spellingTieOnTheSameDateDoesNotDependOnInputOrder() {
        MealAutocomplete a = MealAutocomplete.build(List.of(use("Suppe", 1), use("SUPPE", 1)));
        MealAutocomplete b = MealAutocomplete.build(List.of(use("SUPPE", 1), use("Suppe", 1)));
        assertThat(a.suggest("su", 1)).isEqualTo(b.suggest("su", 1));
    }

    @Test
    void spellingTieOnTheSameDatePrefersTheMoreFrequentThenTheUmlautSpelling() {
        assertThat(texts(MealAutocomplete.build(List.of(use("kaese", 1), use("Käse", 1))).suggest("k", 1)))
                .containsExactly("Käse");
        assertThat(texts(MealAutocomplete.build(List.of(use("Käse", 1), use("kaese", 1))).suggest("k", 1)))
                .containsExactly("Käse");
        // decomposed input is shown composed (NFC) and counts as the same spelling
        assertThat(texts(MealAutocomplete.build(List.of(use("Ka\u0308se", 1), use("kaese", 1))).suggest("k", 1)))
                .containsExactly("Käse");
        // frequency on the same last date beats the umlauts
        assertThat(texts(MealAutocomplete.build(List.of(use("kaese", 1), use("kaese", 5), use("Käse", 1)))
                .suggest("k", 1))).containsExactly("kaese");
        // recency beats everything
        assertThat(texts(MealAutocomplete.build(List.of(use("Käse", 2), use("Käse", 3), use("kaese", 1)))
                .suggest("k", 1))).containsExactly("kaese");
    }

    @Test
    void queryIsNormalizedToo() {
        MealAutocomplete index = MealAutocomplete.build(List.of(use("Grüner Salat", 1)));
        assertThat(texts(index.suggest("  GRUENER   sa", 5))).containsExactly("Grüner Salat");
        assertThat(texts(index.suggest("grün", 5))).containsExactly("Grüner Salat");
        assertThat(texts(index.suggest("tomate", 5))).isEmpty();
    }

    @Test
    void limitAndEmptyQuery() {
        List<MealUsage> usages = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            for (int n = 0; n <= i; n++) {
                usages.add(use("Gericht " + i, n));
            }
        }
        MealAutocomplete index = MealAutocomplete.build(usages);

        assertThat(index.suggest("gericht", 3)).extracting(MealSuggestion::text)
                .containsExactly("Gericht 19", "Gericht 18", "Gericht 17");
        assertThat(index.suggest("", 2)).extracting(MealSuggestion::text).containsExactly("Gericht 19", "Gericht 18");
        assertThat(index.suggest(null, 2)).hasSize(2);
        assertThat(index.suggest("gericht", 0)).isEmpty();
        assertThat(index.suggest("gericht", -1)).isEmpty();
        assertThat(index.suggest("gericht", 1000)).hasSize(20);
        assertThat(MealAutocomplete.build(List.of()).suggest("x", 5)).isEmpty();
    }

    @Test
    void limitDoesNotDropBetterMatchesFoundLater() {
        // the inner match is the most popular, but prefix matches must still win even if found later in the scan
        List<MealUsage> usages = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            usages.add(use("Brotzeit", i));
        }
        usages.add(use("Zeitlos-Salat", 1));
        MealAutocomplete index = MealAutocomplete.build(usages);
        assertThat(texts(index.suggest("zeit", 1))).containsExactly("Zeitlos-Salat");
    }

    @Test
    void isFastForThousandsOfEntries() {
        String[] words = {"Käse", "Spätzle", "Suppe", "Nudeln", "Salat", "Brot", "Reis", "Gemüse", "Fisch", "Öl"};
        List<MealUsage> usages = new ArrayList<>();
        for (int i = 0; i < 50_000; i++) {
            String text = words[i % 10] + " mit " + words[(i / 10) % 10] + " Nr. " + (i % 5_000);
            usages.add(new MealUsage(text, D.minusDays(i % 3650)));
        }

        long start = System.nanoTime();
        MealAutocomplete index = MealAutocomplete.build(usages);
        for (int q = 0; q < 200; q++) {
            assertThat(index.suggest(words[q % 10].substring(0, Math.min(3, words[q % 10].length())), 10)).hasSize(10);
            index.suggest("nr. 4" + (q % 10), 10);
        }
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(index.size()).isEqualTo(5_000);
        // generous bound for slow CI machines; typical is well below 200 ms
        assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
    }
}
