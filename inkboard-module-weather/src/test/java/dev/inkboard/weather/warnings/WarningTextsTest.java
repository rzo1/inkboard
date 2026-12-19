package dev.inkboard.weather.warnings;

import static dev.inkboard.weather.warnings.WarningFixtures.warning;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneId;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class WarningTextsTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void knownEventsInBothLanguagesUnknownInSentenceCase() {
        Warning gusts = warning("a", "SCHWERE STURMBÖEN", 2, "2026-12-08T13:00:00Z", null);
        assertThat(WarningTexts.event(gusts, Locale.GERMANY)).isEqualTo("Schwere Sturmböen");
        assertThat(WarningTexts.event(gusts, Locale.UK)).isEqualTo("Severe gale-force gusts");
        Warning ice = warning("b", "GLÄTTE", 1, "2026-12-08T13:00:00Z", null);
        assertThat(WarningTexts.event(ice, Locale.GERMANY)).isEqualTo("Glätte");
        assertThat(WarningTexts.event(ice, Locale.ENGLISH)).isEqualTo("Slippery roads");
        Warning composed = warning("c", "GEWITTER mit HAGEL", 2, "2026-12-08T13:00:00Z", null);
        assertThat(WarningTexts.event(composed, Locale.GERMANY)).isEqualTo("Gewitter mit Hagel");
        assertThat(WarningTexts.event(composed, Locale.ENGLISH)).isEqualTo("Thunderstorm with hail");
        Warning unknown = warning("d", "STARKES GEWITTER mit STARKEM GRAUPEL", 2, "2026-12-08T13:00:00Z", null);
        assertThat(WarningTexts.event(unknown, Locale.GERMANY)).isEqualTo("Starkes Gewitter mit starkem Graupel");
        assertThat(WarningTexts.event(unknown, Locale.ENGLISH)).isEqualTo("Starkes Gewitter mit starkem Graupel");
        assertThat(WarningTexts.normalize("ORKANARTIGE BÖEN")).isEqualTo("ORKANARTIGE_BOEEN");
        assertThat(WarningTexts.normalize(" UV-INDEX ")).isEqualTo("UV_INDEX");
    }

    @Test
    void everyKnownEventHasBothLanguages() {
        for (String line : new String(WarningFixtures.bytes("/dev/inkboard/weather/warnings_de.properties"),
                java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
            if (line.startsWith("event.")) {
                String key = line.substring(0, line.indexOf('='));
                assertThat(new String(WarningFixtures.bytes("/dev/inkboard/weather/warnings_en.properties"),
                        java.nio.charset.StandardCharsets.UTF_8)).as(key).contains(key + "=");
            }
        }
    }

    @Test
    void thePreliminaryInformationNamesTheHazard() {
        Warning preliminary = WarningFixtures.demoSet().warnings().stream()
                .filter(w -> w.kind() == WarningKind.PRELIMINARY).findFirst().orElseThrow();
        assertThat(WarningTexts.event(preliminary, Locale.GERMANY)).isEqualTo("Orkanböen");
        assertThat(WarningTexts.level(preliminary, Locale.GERMANY)).isEqualTo("Vorabinformation Unwetter");
        assertThat(WarningTexts.event(preliminary, Locale.ENGLISH)).isEqualTo("Hurricane-force gusts");
    }

    @Test
    void composedSevereThunderstormsInBothLanguages() {
        Warning storm = warning("e", "EXTREMES GEWITTER mit ORKANBÖEN, EXTREM HEFTIGEM STARKREGEN und HAGEL", 4,
                "2026-12-08T13:00:00Z", null);
        assertThat(WarningTexts.event(storm, Locale.GERMANY))
                .isEqualTo("Extremes Gewitter mit Orkanböen, extrem heftigem Starkregen und Hagel");
        assertThat(WarningTexts.event(storm, Locale.ENGLISH))
                .isEqualTo("Extreme thunderstorm with hurricane-force gusts, extremely heavy rain and hail");
    }

    @Test
    void theHeadEventIsTheShortFormOfAComposedEvent() {
        Warning storm = warning("e", "SCHWERES GEWITTER mit ORKANBÖEN, HEFTIGEM STARKREGEN und HAGEL", 3,
                "2026-12-08T13:00:00Z", null);
        assertThat(WarningTexts.headEvent(storm, Locale.GERMANY)).isEqualTo("Schweres Gewitter");
        assertThat(WarningTexts.headEvent(storm, Locale.ENGLISH)).isEqualTo("Severe thunderstorm");
        Warning gusts = warning("g", "STURMBÖEN", 2, "2026-12-08T13:00:00Z", null);
        assertThat(WarningTexts.headEvent(gusts, Locale.GERMANY)).isEqualTo(WarningTexts.event(gusts, Locale.GERMANY));
    }

    @Test
    void aPeriodOverADstChangeNamesBothZones() {
        Warning fog = warning("f", "NEBEL", 1, "2026-10-25T00:30:00Z", "2026-10-25T01:30:00Z");
        assertThat(WarningTexts.period(fog, BERLIN, Locale.GERMANY)).isEqualTo("So 02:30 MESZ – 02:30 MEZ");
        assertThat(WarningTexts.period(fog, BERLIN, Locale.UK)).isEqualTo("Sun 02:30 CEST – 02:30 CET");
        Warning night = warning("n", "FROST", 1, "2026-10-24T18:00:00Z", "2026-10-25T08:00:00Z");
        assertThat(WarningTexts.period(night, BERLIN, Locale.GERMANY)).isEqualTo("Sa 20:00 MESZ – So 09:00 MEZ");
    }

    @Test
    void germanCaseOfUnknownEvents() {
        assertThat(WarningTexts.germanCase("EXTREM HEFTIGER STARKREGEN")).isEqualTo("Extrem heftiger Starkregen");
        assertThat(WarningTexts.germanCase("UV-INDEX")).isEqualTo("UV-Index");
        assertThat(WarningTexts.germanCase("STARKER SCHNEEFALL / SCHNEEVERWEHUNG"))
                .isEqualTo("Starker Schneefall / Schneeverwehung");
        assertThat(WarningTexts.germanCase("NEBEL")).isEqualTo("Nebel");
    }

    @Test
    void levelTexts() {
        assertThat(WarningTexts.level(warning("a", "FROST", 1, "2026-12-08T13:00:00Z", null), Locale.GERMANY))
                .isEqualTo("Wetterwarnung");
        assertThat(WarningTexts.level(warning("a", "FROST", 2, "2026-12-08T13:00:00Z", null), Locale.GERMANY))
                .isEqualTo("Markante Wetterwarnung");
        assertThat(WarningTexts.level(warning("a", "ORKANBÖEN", 3, "2026-12-08T13:00:00Z", null), Locale.GERMANY))
                .isEqualTo("Unwetterwarnung");
        assertThat(WarningTexts.level(warning("a", "ORKANBÖEN", 4, "2026-12-08T13:00:00Z", null), Locale.ENGLISH))
                .isEqualTo("Extreme weather warning");
    }

    @Test
    void periodInTheTargetsZone() {
        Warning overnight = warning("a", "ORKANARTIGE BÖEN", 3, "2026-12-08T13:00:00Z", "2026-12-09T05:00:00Z");
        assertThat(WarningTexts.period(overnight, BERLIN, Locale.GERMANY)).isEqualTo("Di 14:00 – Mi 06:00");
        assertThat(WarningTexts.period(overnight, BERLIN, Locale.UK)).isEqualTo("Tue 14:00 – Wed 06:00");
        Warning sameDay = warning("b", "STURMBÖEN", 2, "2026-12-08T08:00:00Z", "2026-12-08T20:00:00Z");
        assertThat(WarningTexts.period(sameDay, BERLIN, Locale.GERMANY)).isEqualTo("Di 09:00 – 21:00");
        Warning open = warning("c", "FROST", 1, "2026-12-08T17:00:00Z", null);
        assertThat(WarningTexts.period(open, BERLIN, Locale.GERMANY)).isEqualTo("ab Di 18:00");
        assertThat(WarningTexts.period(open, BERLIN, Locale.ENGLISH)).isEqualTo("from Tue 18:00");
        assertThat(WarningTexts.period(open, ZoneId.of("UTC"), Locale.GERMANY)).isEqualTo("ab Di 17:00");
    }

    @Test
    void theInstructionIsShortenedToTheAdvice() {
        Warning gusts = WarningFixtures.parse(WarningFixtures.BERGEN).stream()
                .filter(w -> w.event().equals("STURMBÖEN")).findFirst().orElseThrow();
        assertThat(WarningTexts.shortInstruction(gusts)).startsWith("frei stehende Objekte sichern")
                .doesNotContain("Handlungsempfehlungen");
        Warning plain = new Warning("x", null, "NEBEL", WarningGroup.FOG, WarningKind.WARNING, 1, "", "",
                "Hinweis auf: mögliche starke Sichteinschränkungen.", gusts.sent(), gusts.onset(), null, "", null);
        assertThat(WarningTexts.shortInstruction(plain)).isEqualTo("Hinweis auf: mögliche starke Sichteinschränkungen.");
        Warning longOne = new Warning("y", null, "NEBEL", WarningGroup.FOG, WarningKind.WARNING, 1, "", "",
                "Handlungsempfehlungen: " + "sehr lange Empfehlung ".repeat(30), gusts.sent(), gusts.onset(), null, "",
                null);
        assertThat(WarningTexts.shortInstruction(longOne)).hasSizeLessThanOrEqualTo(WarningTexts.MAX_INSTRUCTION + 1)
                .endsWith("…");
    }

    @Test
    void preliminaryHazardsInTheDativeFindTheCatalog() {
        assertThat(WarningTexts.catalogKey("HEFTIGEM STARKREGEN")).isEqualTo("HEFTIGER_STARKREGEN");
        assertThat(WarningTexts.catalogKey("SCHWEREM GEWITTER")).isEqualTo("SCHWERES_GEWITTER");
        assertThat(WarningTexts.catalogKey("ORKANARTIGEN BÖEN")).isEqualTo("ORKANARTIGE_BOEEN");
        assertThat(WarningTexts.catalogKey("ORKANBÖEN")).isEqualTo("ORKANBOEEN");
        assertThat(WarningTexts.catalogKey("UNBEKANNTEM ZEUG")).isNull();
        assertThat(WarningTexts.catalogKey("")).isNull();
    }
}
