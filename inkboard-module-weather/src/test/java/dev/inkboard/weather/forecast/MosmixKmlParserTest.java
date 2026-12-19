package dev.inkboard.weather.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import dev.inkboard.weather.TestFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class MosmixKmlParserTest {

    private static final String HEAD = """
            <?xml version="1.0" encoding="ISO-8859-1" standalone="yes"?>
            <kml:kml xmlns:dwd="https://opendata.dwd.de/weather/lib/pointforecast_dwd_extension_V1_0.xsd" \
            xmlns:kml="http://www.opengis.net/kml/2.2">
              <kml:Document>
                <kml:ExtendedData>
                  <dwd:ProductDefinition>
                    <dwd:IssueTime>2026-12-06T09:00:00.000Z</dwd:IssueTime>
                    <dwd:ForecastTimeSteps>
                      <dwd:TimeStep>2026-12-06T10:00:00.000Z</dwd:TimeStep>
                      <dwd:TimeStep>2026-12-06T11:00:00.000Z</dwd:TimeStep>
                      <dwd:TimeStep>2026-12-06T12:00:00.000Z</dwd:TimeStep>
                    </dwd:ForecastTimeSteps>
                  </dwd:ProductDefinition>
                </kml:ExtendedData>
                <kml:Placemark>
                  <kml:name>Q246</kml:name>
                  <kml:description>NECKARWESTHEIM KKW</kml:description>
                  <kml:ExtendedData>
            """;
    private static final String TAIL = """
                  </kml:ExtendedData>
                  <kml:Point><kml:coordinates>9.17,49.03,180.0</kml:coordinates></kml:Point>
                </kml:Placemark>
              </kml:Document>
            </kml:kml>
            """;

    @Test
    void parsesTheRealFixture() throws MosmixParseException {
        MosmixDocument doc = MosmixKmlParser.parse(KmzReader.extractKml(TestFixtures.bytes(TestFixtures.KMZ_Q246)));

        assertThat(doc.stationId()).isEqualTo("Q246");
        assertThat(doc.stationName()).isEqualTo("NECKARWESTHEIM KKW");
        assertThat(doc.latitude()).isEqualTo(49.03);
        assertThat(doc.longitude()).isEqualTo(9.17);
        assertThat(doc.elevationMeters()).isEqualTo(180.0);
        assertThat(doc.issueTime()).isEqualTo(Instant.parse("2026-12-06T09:00:00Z"));
        assertThat(doc.steps()).hasSize(247);
        assertThat(doc.steps().getFirst().time()).isEqualTo(Instant.parse("2026-12-06T10:00:00Z"));
        assertThat(doc.steps().getLast().time()).isEqualTo(Instant.parse("2026-12-16T16:00:00Z"));
        assertThat(doc.elementsPresent()).containsExactlyInAnyOrderElementsOf(MosmixKmlParser.ELEMENTS);
        assertThat(doc.lengthMismatches()).isZero();
        assertThat(doc.station()).get().satisfies(s -> {
            assertThat(s.id()).isEqualTo("Q246");
            assertThat(s.elevationMeters()).isEqualTo(180);
        });
    }

    @Test
    void convertsAllElementsOfTheFirstStep() throws MosmixParseException {
        // PPPP 104070 TTT 271.35 Td 268.75 DD 119 FF 1.03 FX1 2.06 N 27 Neff 18 ww 0 wwP 1 RR1c 0 RRS1c 0 R101 1 SunD1 2820
        ForecastStep s = parseFixture().steps().getFirst();

        assertThat(s.temperatureC()).isEqualTo(-1.8);
        assertThat(s.dewPointC()).isEqualTo(-4.4);
        assertThat(s.windDirectionDeg()).isEqualTo(119.0);
        assertThat(s.windSpeedKmh()).isEqualTo(3.71);
        assertThat(s.windGustKmh()).isEqualTo(7.42);
        assertThat(s.cloudCoverPct()).isEqualTo(27.0);
        assertThat(s.effectiveCloudCoverPct()).isEqualTo(18.0);
        assertThat(s.weatherCode()).isZero();
        assertThat(s.precipitationOccurrencePct()).isEqualTo(1.0);
        assertThat(s.precipitationMm()).isEqualTo(0.0);
        assertThat(s.snowRainEquivalentMm()).isEqualTo(0.0);
        assertThat(s.precipitationProbabilityPct()).isEqualTo(1.0);
        assertThat(s.sunshineSeconds()).isEqualTo(2820.0);
        assertThat(s.pressureHpa()).isEqualTo(1040.7);
        assertThat(s.iconCloudCoverPct()).isEqualTo(18.0);
        assertThat(s.displayPrecipitationProbabilityPct()).isEqualTo(1.0);
    }

    @Test
    void readsARainyStepAndTheMissingWwOfTheLastStep() throws MosmixParseException {
        MosmixDocument doc = parseFixture();
        // index 68: 2026-12-09T06:00Z, ww 61, RR1c 0.30, R101 53, TTT 274.75
        ForecastStep rain = doc.steps().get(68);
        assertThat(rain.time()).isEqualTo(Instant.parse("2026-12-09T06:00:00Z"));
        assertThat(rain.weatherCode()).isEqualTo(61);
        assertThat(rain.precipitationMm()).isEqualTo(0.3);
        assertThat(rain.precipitationProbabilityPct()).isEqualTo(53.0);
        assertThat(rain.temperatureC()).isEqualTo(1.6);

        // the last value of ww in the file is "-"
        ForecastStep last = doc.steps().getLast();
        assertThat(last.weatherCode()).isNull();
        assertThat(last.temperatureC()).isEqualTo(3.5);
    }

    @Test
    void missingElementsAreNullAndDashesAreMissing() throws MosmixParseException {
        String kml = HEAD + """
                    <dwd:Forecast dwd:elementName="TTT"><dwd:value>  273.15  -  283.15 </dwd:value></dwd:Forecast>
                    <dwd:Forecast dwd:elementName="ww"><dwd:value>  -  -  95.00 </dwd:value></dwd:Forecast>
                    <dwd:Forecast dwd:elementName="TX"><dwd:value>  -  -  - </dwd:value></dwd:Forecast>
                """ + TAIL;
        MosmixDocument doc = MosmixKmlParser.parse(bytes(kml));

        assertThat(doc.steps()).extracting(ForecastStep::temperatureC).containsExactly(0.0, null, 10.0);
        assertThat(doc.steps()).extracting(ForecastStep::weatherCode).containsExactly(null, null, 95);
        assertThat(doc.steps()).extracting(ForecastStep::windSpeedKmh).containsOnlyNulls();
        assertThat(doc.steps()).extracting(ForecastStep::precipitationMm).containsOnlyNulls();
        assertThat(doc.elementsPresent()).containsExactlyInAnyOrder("TTT", "ww");
    }

    @Test
    void shortAndLongValueListsArePaddedOrCut() throws MosmixParseException {
        String kml = HEAD + """
                    <dwd:Forecast dwd:elementName="TTT"><dwd:value>273.15</dwd:value></dwd:Forecast>
                    <dwd:Forecast dwd:elementName="FF"><dwd:value>1 2 3 4 5</dwd:value></dwd:Forecast>
                    <dwd:Forecast dwd:elementName="N"><dwd:value></dwd:value></dwd:Forecast>
                """ + TAIL;
        MosmixDocument doc = MosmixKmlParser.parse(bytes(kml));

        assertThat(doc.steps()).extracting(ForecastStep::temperatureC).containsExactly(0.0, null, null);
        assertThat(doc.steps()).extracting(ForecastStep::windSpeedKmh).containsExactly(3.6, 7.2, 10.8);
        assertThat(doc.steps()).extracting(ForecastStep::cloudCoverPct).containsOnlyNulls();
        assertThat(doc.lengthMismatches()).isEqualTo(3);
    }

    @Test
    void garbageNumbersAndInvalidCodesBecomeNull() throws MosmixParseException {
        String kml = HEAD + """
                    <dwd:Forecast dwd:elementName="TTT"><dwd:value>abc NaN Infinity</dwd:value></dwd:Forecast>
                    <dwd:Forecast dwd:elementName="ww"><dwd:value>-5 100 61.4</dwd:value></dwd:Forecast>
                    <dwd:Forecast dwd:elementName="N"><dwd:value>-1 100.5 50</dwd:value></dwd:Forecast>
                """ + TAIL;
        MosmixDocument doc = MosmixKmlParser.parse(bytes(kml));

        assertThat(doc.steps()).extracting(ForecastStep::temperatureC).containsOnlyNulls();
        // ww must be an integer code 0-99
        assertThat(doc.steps()).extracting(ForecastStep::weatherCode).containsOnlyNulls();
        // out of the plausible range
        assertThat(doc.steps()).extracting(ForecastStep::cloudCoverPct).containsExactly(null, null, 50.0);
    }

    @Test
    void namespacePrefixesDoNotMatter() throws MosmixParseException {
        String kml = (HEAD + """
                    <dwd:Forecast dwd:elementName="TTT"><dwd:value>273.15 274.15 275.15</dwd:value></dwd:Forecast>
                """ + TAIL).replace("dwd:", "d:").replace("xmlns:dwd", "xmlns:d").replace("kml:", "")
                .replace("xmlns:kml=", "xmlns=");
        MosmixDocument doc = MosmixKmlParser.parse(bytes(kml));

        assertThat(doc.stationId()).isEqualTo("Q246");
        assertThat(doc.steps()).extracting(ForecastStep::temperatureC).containsExactly(0.0, 1.0, 2.0);
    }

    @Test
    void truncatedFilesFailCleanly() {
        byte[] full = KmzReaderTestSupport.fixtureKml();
        for (int cut : new int[] {0, 10, 200, 3_000, full.length / 2, full.length - 300, full.length - 40}) {
            byte[] truncated = Arrays.copyOf(full, cut);
            assertThatThrownBy(() -> MosmixKmlParser.parse(truncated)).as("cut at %d", cut)
                    .isInstanceOf(MosmixParseException.class);
        }
    }

    @Test
    void fileCutAfterThePlacemarkIsStillComplete() throws MosmixParseException {
        String full = new String(KmzReaderTestSupport.fixtureKml(), StandardCharsets.ISO_8859_1);
        String cut = full.substring(0, full.indexOf("</kml:Placemark>") + "</kml:Placemark>".length());

        assertThat(MosmixKmlParser.parse(cut.getBytes(StandardCharsets.ISO_8859_1)).steps()).hasSize(247);
    }

    @Test
    void requiresIssueTimeTimeStepsAndPlacemark() {
        assertThatThrownBy(() -> MosmixKmlParser.parse(bytes((HEAD + TAIL)
                .replace("<dwd:IssueTime>2026-12-06T09:00:00.000Z</dwd:IssueTime>", ""))))
                .isInstanceOf(MosmixParseException.class).hasMessageContaining("IssueTime");
        assertThatThrownBy(() -> MosmixKmlParser.parse(bytes((HEAD + TAIL)
                .replaceAll("<dwd:TimeStep>[^<]*</dwd:TimeStep>", ""))))
                .isInstanceOf(MosmixParseException.class).hasMessageContaining("TimeSteps");
        assertThatThrownBy(() -> MosmixKmlParser.parse(bytes((HEAD + TAIL)
                .replace("<kml:name>Q246</kml:name>", ""))))
                .isInstanceOf(MosmixParseException.class).hasMessageContaining("Placemark");
        assertThatThrownBy(() -> MosmixKmlParser.parse(bytes((HEAD + TAIL)
                .replace("2026-12-06T11:00:00.000Z", "tomorrow"))))
                .isInstanceOf(MosmixParseException.class).hasMessageContaining("tomorrow");
        assertThatThrownBy(() -> MosmixKmlParser.parse(bytes("<html><body>404</body></html>")))
                .isInstanceOf(MosmixParseException.class);
    }

    @Test
    void externalEntitiesAreNotResolved() {
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE kml [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <kml:kml xmlns:kml="http://www.opengis.net/kml/2.2"><kml:Document><kml:Placemark>
                <kml:name>&xxe;</kml:name></kml:Placemark></kml:Document></kml:kml>
                """;
        assertThatThrownBy(() -> MosmixKmlParser.parse(bytes(xxe))).isInstanceOf(MosmixParseException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("root:"));
    }

    @Test
    void coordinatesAreOptional() throws MosmixParseException {
        MosmixDocument doc = MosmixKmlParser.parse(bytes((HEAD + TAIL)
                .replace("<kml:coordinates>9.17,49.03,180.0</kml:coordinates>", "<kml:coordinates>x</kml:coordinates>")));
        assertThat(doc.latitude()).isNull();
        assertThat(doc.station()).isEmpty();
        assertThat(doc.steps()).hasSize(3);
    }

    private static MosmixDocument parseFixture() throws MosmixParseException {
        return MosmixKmlParser.parse(KmzReaderTestSupport.fixtureKml());
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void temperatureValuesMatchTheFixtureWithinRounding() throws MosmixParseException {
        // independent check of the whole TTT series against a direct conversion of the raw values
        String kml = new String(KmzReaderTestSupport.fixtureKml(), StandardCharsets.ISO_8859_1);
        int start = kml.indexOf("dwd:elementName=\"TTT\"");
        String raw = kml.substring(kml.indexOf("<dwd:value>", start) + 11, kml.indexOf("</dwd:value>", start)).strip();
        String[] values = raw.split("\\s+");
        MosmixDocument doc = MosmixKmlParser.parse(kml.getBytes(StandardCharsets.ISO_8859_1));
        for (int i = 0; i < values.length; i++) {
            assertThat(doc.steps().get(i).temperatureC())
                    .isCloseTo(Double.parseDouble(values[i]) - 273.15, within(0.0051));
        }
    }
}
