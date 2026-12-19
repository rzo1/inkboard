package dev.inkboard.waste.type;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Drop-off points, bring banks and opening days are told apart from kerbside pickups. */
class DropOffTest {

    @ParameterizedTest
    @ValueSource(strings = {"Glas, Depotcontainer", "Glascontainer-Leerung", "Altglascontainer",
            "Wertstoffhof: Annahme Grünschnitt", "Wertstoff-Hof geöffnet", "Grüngutplatz geöffnet",
            "Grünschnitt-Sammelplatz geöffnet", "Häckselplätze", "Grunschnitt Sammelstelle", "Grungutplatz geoffnet",
            "Christbaum-Sammelstelle", "Öffnungszeiten Recyclinghof", "Ausgabe Gelbe Säcke", "Kompostanlage offen",
            "Sperrmüll Anlieferung Deponie"})
    void dropOffPointsAreRecognized(String summary) {
        assertThat(WasteClassifier.isDropOff(summary)).as(summary).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Restmüll", "Biotonne", "Gelber Sack", "Gelber Sack (Wertstoffen)", "Altpapier",
            "Papiertonne", "Glastonne", "Sperrmüll auf Abruf", "Grünschnittabfuhr", "Christbaumabholung",
            "Rest- und Biomüll", "Wertstofftonne", "Restmüll (verschoben wegen Feiertag)", "Schadstoffmobil", ""})
    void kerbsidePickupsAreNoDropOff(String summary) {
        assertThat(WasteClassifier.isDropOff(summary)).as(summary).isFalse();
    }
}
