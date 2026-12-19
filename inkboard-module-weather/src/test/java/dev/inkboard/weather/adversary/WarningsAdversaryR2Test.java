package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.warnings.Warning;
import dev.inkboard.weather.warnings.WarningFixtures;
import dev.inkboard.weather.warnings.WarningGroup;
import dev.inkboard.weather.warnings.WarningKind;
import dev.inkboard.weather.warnings.WarningTexts;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * Adversary round 2 of the DWD weather warnings (feat/warnings-fix1).
 *
 * <p>Reference: DWD's official list of warning events, "Warnungen (WW/WU) - Stand: 01.02.2024"
 * (https://www.dwd.de/DE/leistungen/opendata/help/warnungen/warning_codes_pdf.pdf), checked on 2026-12-19.
 */
class WarningsAdversaryR2Test {

    private static final Instant SENT = Instant.parse("2026-12-08T06:00:00Z");

    /** Official DWD events (EC_II, EVENT) that reach the municipality layer, all levels. */
    private static final List<String> OFFICIAL_EVENTS = List.of(
            "GEWITTER", "STARKES GEWITTER", // FROST is "Frost" in both languages
            "SCHWERES GEWITTER mit ORKANBÖEN",
            "SCHWERES GEWITTER mit EXTREMEN ORKANBÖEN",
            "SCHWERES GEWITTER mit HEFTIGEM STARKREGEN",
            "SCHWERES GEWITTER mit ORKANBÖEN und HEFTIGEM STARKREGEN",
            "SCHWERES GEWITTER mit EXTREMEN ORKANBÖEN und HEFTIGEM STARKREGEN",
            "SCHWERES GEWITTER mit HEFTIGEM STARKREGEN und HAGEL",
            "SCHWERES GEWITTER mit ORKANBÖEN, HEFTIGEM STARKREGEN und HAGEL",
            "SCHWERES GEWITTER mit EXTREMEN ORKANBÖEN, HEFTIGEM STARKREGEN und HAGEL",
            "WINDBÖEN", "STURMBÖEN", "SCHWERE STURMBÖEN", "ORKANARTIGE BÖEN", "ORKANBÖEN", "EXTREME ORKANBÖEN",
            "NEBEL", "STARKREGEN", "HEFTIGER STARKREGEN", "DAUERREGEN", "ERGIEBIGER DAUERREGEN",
            "EXTREM ERGIEBIGER DAUERREGEN", "EXTREM HEFTIGER STARKREGEN", "LEICHTER SCHNEEFALL", "SCHNEEFALL",
            "STARKER SCHNEEFALL", "EXTREM STARKER SCHNEEFALL", "SCHNEEVERWEHUNG", "STARKE SCHNEEVERWEHUNG",
            "EXTREM STARKE SCHNEEVERWEHUNG", "STRENGER FROST", "GLÄTTE", "GLATTEIS", "EXTREMES GLATTEIS",
            "MARKANTE GLÄTTE", "TAUWETTER", "STARKES TAUWETTER",
            "SCHWERES GEWITTER mit EXTREM HEFTIGEM STARKREGEN und HAGEL",
            "EXTREMES GEWITTER mit ORKANBÖEN, EXTREM HEFTIGEM STARKREGEN und HAGEL",
            "UV-INDEX", "HITZE", "EXTREME HITZE",
            "STARKWIND", "STURM");

    /** Official preliminary information events ("Vorabinformationen Unwetter (WP)", Stufe "ab 3"). */
    private static final List<String> OFFICIAL_PRELIMINARY = List.of(
            "VORABINFORMATION SCHWERES GEWITTER", "VORABINFORMATION ORKANBÖEN",
            "VORABINFORMATION HEFTIGER / ERGIEBIGER REGEN",
            "VORABINFORMATION STARKER SCHNEEFALL / SCHNEEVERWEHUNG", "VORABINFORMATION GLATTEIS",
            "VORABINFORMATION STARKES TAUWETTER");

    private static Warning warning(String event, int level) {
        return new Warning("id-" + event, null, event, WarningGroup.of(null, event),
                event.contains("HITZE") ? WarningKind.HEAT : event.startsWith("UV") ? WarningKind.UV
                        : WarningKind.WARNING,
                level, "Amtliche WARNUNG vor " + event, "", "", SENT, SENT, SENT.plus(Duration.ofHours(6)),
                "Lauffen am Neckar", 808125056L);
    }

    /**
     * The event catalog (warnings_de/en.properties) covers only part of DWD's official event list. Every missing
     * event, among them all "SCHWERES GEWITTER mit ..." Unwetterwarnungen (the most common level 3-4 warnings in
     * summer), HITZE (247; the catalog has STARKE_HITZE, which DWD does not use), EXTREMES GLATTEIS and MARKANTE
     * GLÄTTE, falls back to German sentence case: the English Kindle shows "Schweres gewitter mit orkanböen".
     */
    @Test
    void everyOfficialDwdEventIsTranslatedToEnglish() {
        SoftAssertions soft = new SoftAssertions();
        for (String event : OFFICIAL_EVENTS) {
            String english = WarningTexts.event(warning(event, 3), Locale.ENGLISH);
            String german = WarningTexts.event(warning(event, 3), Locale.GERMAN);
            soft.assertThat(english).as("English name of %s (German: %s)", event, german).isNotEqualTo(german);
        }
        soft.assertAll();
    }

    /**
     * The fallback lower-cases every word, so the German Kindle (the default language) shows wrong German
     * orthography for the same events: nouns must stay capitalized.
     */
    @Test
    void germanFallbackKeepsNounsCapitalized() {
        assertThat(WarningTexts.event(warning("SCHWERES GEWITTER mit ORKANBÖEN", 3), Locale.GERMAN))
                .isEqualTo("Schweres Gewitter mit Orkanböen");
        assertThat(WarningTexts.event(warning("SCHWERES GEWITTER mit HEFTIGEM STARKREGEN und HAGEL", 3),
                Locale.GERMAN)).isEqualTo("Schweres Gewitter mit heftigem Starkregen und Hagel");
    }

    /**
     * Official preliminary events carry the hazard in EVENT ("VORABINFORMATION ORKANBÖEN"), not the generic
     * "VORABINFORMATION UNWETTER" of the synthetic fixture. Without "vor ..." in the headline the widget shows
     * "Vorabinformation orkanböen" in both languages.
     */
    @Test
    void officialPreliminaryEventsAreTranslated() {
        SoftAssertions soft = new SoftAssertions();
        for (String event : OFFICIAL_PRELIMINARY) {
            Warning w = new Warning("p-" + event, null, event, WarningGroup.of(null, event),
                    WarningKind.PRELIMINARY, 3, "", "", "", SENT, SENT, SENT.plus(Duration.ofHours(12)),
                    "Lauffen am Neckar", 808125056L);
            String english = WarningTexts.event(w, Locale.ENGLISH);
            soft.assertThat(english).as("English name of %s", event)
                    .isNotEqualTo(WarningTexts.event(w, Locale.GERMAN))
                    .doesNotContainIgnoringCase("vorabinformation");
        }
        soft.assertAll();
    }

    /**
     * DWD classifies a Vorabinformation Unwetter as "Stufe ab 3" (red, hatched), and the builder's own decision
     * counts it as level 3 for the min-level filter. The display order still uses CAP level 1: in the builder's demo
     * (Tuesday 13:30) it is the last of six current warnings, behind level-1 frost and Glätte, so with the default
     * maxItems=4 the announced Unwetter is cut to "+2 weitere" while level-1 warnings are shown.
     */
    @Test
    void aPreliminaryInformationRanksWithSevereWeatherNotBehindLevelOne() {
        List<Warning> current = WarningFixtures.demoSet().current(WarningFixtures.DEMO_NOW);
        int preliminary = indexOf(current, WarningKind.PRELIMINARY);
        assertThat(preliminary).as("demo has a Vorabinformation").isNotNegative();
        assertThat(preliminary).as("position of the Vorabinformation in %s", current.stream()
                .map(w -> w.level() + " " + w.event()).toList())
                .isLessThan(4); // shown with the default maxItems of 4
        for (int i = 0; i < preliminary; i++) {
            assertThat(current.get(i).level()).as("ranked above the Vorabinformation: " + current.get(i).event())
                    .isGreaterThanOrEqualTo(3);
        }
    }

    private static int indexOf(List<Warning> warnings, WarningKind kind) {
        for (int i = 0; i < warnings.size(); i++) {
            if (warnings.get(i).kind() == kind) {
                return i;
            }
        }
        return -1;
    }

}
