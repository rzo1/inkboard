package dev.inkboard.weather.dwd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Locale;
import org.junit.jupiter.api.Test;

class DwdTest {

    @Test
    void mosmixLatestUrl() {
        assertThat(DwdEndpoints.mosmixLatest("q246")).hasToString(
                "https://opendata.dwd.de/weather/local_forecasts/mos/MOSMIX_L/single_stations/Q246/kml/"
                        + "MOSMIX_L_LATEST_Q246.kmz");
        assertThat(DwdEndpoints.mosmixLatest(" 10389 ").toString()).endsWith("/10389/kml/MOSMIX_L_LATEST_10389.kmz");
    }

    @Test
    void stationIdsAreValidatedBecauseTheyBecomeUrlsAndFileNames() {
        for (String bad : new String[] {"", "123", "123456", "../x", "Q24?", "Q 46", "Q246/../.."}) {
            assertThat(DwdEndpoints.isValidStationId(bad)).as(bad).isFalse();
            assertThatThrownBy(() -> DwdEndpoints.mosmixLatest(bad)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(DwdEndpoints.isValidStationId(null)).isFalse();
        assertThat(DwdEndpoints.normalizeStationId("p0248")).isEqualTo("P0248");
    }

    @Test
    void stationCatalogUrlIsHttps() {
        assertThat(DwdEndpoints.STATION_CATALOG.getScheme()).isEqualTo("https");
        assertThat(DwdEndpoints.STATION_CATALOG.getPath()).endsWith("mosmix_stationskatalog.cfg");
    }

    @Test
    void attribution() {
        assertThat(DwdAttribution.GERMAN).isEqualTo("Quelle: Deutscher Wetterdienst");
        assertThat(DwdAttribution.ENGLISH).isEqualTo("Source: Deutscher Wetterdienst");
        assertThat(DwdAttribution.text(Locale.GERMANY)).isEqualTo(DwdAttribution.GERMAN);
        assertThat(DwdAttribution.text(Locale.ENGLISH)).isEqualTo(DwdAttribution.ENGLISH);
        assertThat(DwdAttribution.text(Locale.UK)).isEqualTo(DwdAttribution.ENGLISH);
        assertThat(DwdAttribution.text(Locale.FRENCH)).isEqualTo(DwdAttribution.GERMAN);
        assertThat(DwdAttribution.text(null)).isEqualTo(DwdAttribution.GERMAN);
    }
}
