package dev.inkboard.weather.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import dev.inkboard.weather.TestFixtures;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class StationCatalogParserTest {

    @Test
    void parsesTheRealCatalogWithoutSkippingLines() {
        StationCatalogParser.Result result = StationCatalogParser.parse(TestFixtures.bytes(TestFixtures.CATALOG));

        assertThat(result.skippedLines()).isZero();
        assertThat(result.stations()).hasSize(2860);
    }

    @Test
    void convertsDegreesAndMinutesToDecimalDegrees() {
        StationCatalog catalog = TestFixtures.catalog();

        // "10389 ---- BERLIN-ALEX.          52.31   13.25    37"
        Station alex = catalog.byId("10389").orElseThrow();
        assertThat(alex.name()).isEqualTo("BERLIN-ALEX.");
        assertThat(alex.latitude()).isCloseTo(52 + 31 / 60.0, within(1e-9));
        assertThat(alex.longitude()).isCloseTo(13 + 25 / 60.0, within(1e-9));
        assertThat(alex.elevationMeters()).isEqualTo(37);

        // " Q246 ---- NECKARWESTHEIM KKW    49.02    9.10   180" (leading blank in the id column)
        Station q246 = catalog.byId("Q246").orElseThrow();
        assertThat(q246.name()).isEqualTo("NECKARWESTHEIM KKW");
        assertThat(q246.latitude()).isCloseTo(49 + 2 / 60.0, within(1e-9));
        assertThat(q246.longitude()).isCloseTo(9 + 10 / 60.0, within(1e-9));
        assertThat(q246.elevationMeters()).isEqualTo(180);
    }

    @Test
    void handlesNegativeCoordinatesAndLatin1Names() {
        StationCatalog catalog = TestFixtures.catalog();

        // "01001 ENJA JAN MAYEN             70.56   -8.40    10"
        Station janMayen = catalog.byId("01001").orElseThrow();
        assertThat(janMayen.longitude()).isCloseTo(-(8 + 40 / 60.0), within(1e-9));

        // "83809 SBSJ SÃO JOSÉ DOS CAMPOS  -23.14  -45.52   646" (20 character name, ISO-8859-1)
        Station saoJose = catalog.byId("83809").orElseThrow();
        assertThat(saoJose.name()).isEqualTo("SÃO JOSÉ DOS CAMPOS");
        assertThat(saoJose.latitude()).isCloseTo(-(23 + 14 / 60.0), within(1e-9));
        assertThat(saoJose.longitude()).isCloseTo(-(45 + 52 / 60.0), within(1e-9));

        assertThat(catalog.byId("Q671").orElseThrow().name()).isEqualTo("MÜNSINGEN-APFELSTETT");
    }

    @Test
    void decodesUtf8IfTheFileIsValidUtf8() {
        String text = """
                ID    ICAO NAME                 LAT    LON     ELEV
                ----- ---- -------------------- -----  ------- -----
                 Q671 ---- MÜNSINGEN-APFELSTETT  48.23    9.29   750
                """;
        StationCatalogParser.Result result = StationCatalogParser.parse(text.getBytes(StandardCharsets.UTF_8));
        assertThat(result.stations()).singleElement().extracting(Station::name).isEqualTo("MÜNSINGEN-APFELSTETT");

        StationCatalogParser.Result latin1 = StationCatalogParser.parse(text.getBytes(StandardCharsets.ISO_8859_1));
        assertThat(latin1.stations()).singleElement().extracting(Station::name).isEqualTo("MÜNSINGEN-APFELSTETT");
    }

    @Test
    void skipsMalformedLinesAndKeepsTheFirstOfDuplicateIds() {
        String text = """
                ID    ICAO NAME                 LAT    LON     ELEV
                ----- ---- -------------------- -----  ------- -----
                10389 ---- BERLIN-ALEX.          52.31   13.25    37
                10389 ---- DUPLICATE             10.00   10.00    10
                garbage
                1#389 ---- BAD ID                52.31   13.25    37
                10390 ---- NO COORDINATES
                10391 ---- BAD LAT               95.00   13.25    37
                10392 ---- BAD MINUTES           52.75   13.25    37

                10393 ---- OK                    52.00   13.00    -5
                """;
        StationCatalogParser.Result result = StationCatalogParser.parse(text);

        assertThat(result.stations()).extracting(Station::id).containsExactly("10389", "10393");
        assertThat(result.stations().getFirst().name()).isEqualTo("BERLIN-ALEX.");
        assertThat(result.stations().get(1).elevationMeters()).isEqualTo(-5);
        // garbage, bad id, no coordinates, latitude out of range, minutes > 60 (blank lines are not counted)
        assertThat(result.skippedLines()).isEqualTo(5);
    }

    @Test
    void degreesMinutes() {
        assertThat(StationCatalogParser.degreesMinutes("52.31")).isCloseTo(52.516667, within(1e-6));
        assertThat(StationCatalogParser.degreesMinutes("-0.30")).isCloseTo(-0.5, within(1e-9));
        assertThat(StationCatalogParser.degreesMinutes("49.0")).isEqualTo(49.0);
        assertThat(StationCatalogParser.degreesMinutes("9")).isEqualTo(9.0);
        assertThat(StationCatalogParser.degreesMinutes("41.60")).isEqualTo(42.0);
        assertThatThrownBy(() -> StationCatalogParser.degreesMinutes("41.61"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
