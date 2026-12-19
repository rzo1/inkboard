package dev.inkboard.waste.type;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class WasteClassifierTest {

    private static final WasteClassifier DEFAULTS = new WasteClassifier(WasteRule.DEFAULTS);

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            "Restmüll|RESIDUAL",
            "RESTMUELL 14-tägig|RESIDUAL",
            "Restabfall (80 l)|RESIDUAL",
            "Hausmüll|RESIDUAL",
            "Graue Tonne|RESIDUAL",
            "Biotonne|ORGANIC",
            "Bioabfall|ORGANIC",
            "Braune Tonne|ORGANIC",
            "Altpapier|PAPER",
            "Papier/Pappe/Kartonage|PAPER",
            "Blaue Tonne|PAPER",
            "Gelber Sack|PACKAGING",
            "gelbe säcke|PACKAGING",
            "Gelbe Tonne|PACKAGING",
            "Wertstofftonne|PACKAGING",
            "Leichtverpackungen (LVP)|PACKAGING",
            "Glas|GLASS",
            "Altglas-Container|GLASS",
            "Sperrmüll|BULKY",
            "SPERRMUELL auf Abruf|BULKY",
            "Grünschnitt|GREEN",
            "Gruenschnitt|GREEN",
            "Häckselgut-Sammlung|GREEN",
            "Christbaumabholung|GREEN",
            "Schadstoffmobil|HAZARDOUS",
            "Problemstoffsammlung|HAZARDOUS",
            "Giftmobil|HAZARDOUS",
            "Rathaus geschlossen|OTHER",
            "|OTHER"})
    void defaultRulesKnowTheUsualNames(String summary, WasteType type) {
        assertThat(DEFAULTS.types(summary == null ? "" : summary)).containsExactly(type);
    }

    @Test
    void aSummaryWithSeveralTypesGivesAllOfThem() {
        assertThat(DEFAULTS.types("Rest- und Biomüll")).containsExactlyInAnyOrder(WasteType.RESIDUAL,
                WasteType.ORGANIC);
        assertThat(DEFAULTS.types("Papier + Gelber Sack")).containsExactlyInAnyOrder(WasteType.PAPER,
                WasteType.PACKAGING);
    }

    @Test
    void normalizationIgnoresCaseUmlautsAccentsAndPunctuation() {
        assertThat(WasteClassifier.normalize("  Grün-Schnitt (ÄÖÜß) é ")).isEqualTo("gruen schnitt aeoeuess e");
        assertThat(WasteClassifier.normalize("Gru\u0308nschnitt")).isEqualTo("gruenschnitt");
        assertThat(new WasteClassifier(List.of(new WasteRule("grün-schnitt", WasteType.GREEN)))
                .types("GRÜN SCHNITT")).containsExactly(WasteType.GREEN);
    }

    /** Compound keywords ignore spaces and hyphens; short keywords do not match across a word boundary. */
    @Test
    void compoundKeywordsMatchIndependentlyOfSpacesAndHyphens() {
        WasteClassifier classifier = new WasteClassifier(List.of(new WasteRule("Altpapiertonne", WasteType.PAPER),
                new WasteRule("Gelbe Tonne", WasteType.PACKAGING), new WasteRule("Glas", WasteType.GLASS)));
        assertThat(classifier.types("Altpapier-Tonne")).containsExactly(WasteType.PAPER);
        assertThat(classifier.types("Altpapier Tonne")).containsExactly(WasteType.PAPER);
        assertThat(classifier.types("Gelbetonne")).containsExactly(WasteType.PACKAGING);
        assertThat(classifier.types("Gl as")).containsExactly(WasteType.OTHER);
        assertThat(new WasteClassifier(WasteRule.DEFAULTS).types("Wertstoffhof geöffnet"))
                .containsExactly(WasteType.OTHER);
    }

    @Test
    void ownRulesReplaceTheDefaults() {
        WasteClassifier own = new WasteClassifier(List.of(new WasteRule("Tonne A", WasteType.RESIDUAL),
                new WasteRule("Tonne B", WasteType.ORGANIC)));
        assertThat(own.types("Leerung Tonne B")).containsExactly(WasteType.ORGANIC);
        assertThat(own.types("Restmüll")).containsExactly(WasteType.OTHER);
    }

    @Test
    void otherIsNeverARuleType() {
        assertThatThrownBy(() -> new WasteRule("x", WasteType.OTHER)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void typesHaveLabelsInBothLanguages() {
        for (WasteType type : WasteType.values()) {
            assertThat(type.label(java.util.Locale.GERMAN)).isNotBlank();
            assertThat(type.label(java.util.Locale.ENGLISH)).isNotBlank();
            assertThat(WasteType.parse(type.id())).contains(type);
        }
        assertThat(WasteType.PACKAGING.label(java.util.Locale.GERMAN)).isEqualTo("Gelber Sack");
    }
}
