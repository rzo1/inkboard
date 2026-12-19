package dev.inkboard.weather.warnings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class WarningsParserTest {

    @Test
    void theRecordedAnswerOfDwdForAPoint() {
        List<Warning> warnings = WarningFixtures.parse(WarningFixtures.BERGEN);
        assertThat(warnings).hasSize(4);
        assertThat(warnings).extracting(Warning::event)
                .containsExactlyInAnyOrder("FROST", "GLÄTTE", "WINDBÖEN", "STURMBÖEN");
        Warning gusts = warnings.stream().filter(w -> w.event().equals("STURMBÖEN")).findFirst().orElseThrow();
        assertThat(gusts.level()).isEqualTo(2);
        assertThat(gusts.group()).isEqualTo(WarningGroup.WIND);
        assertThat(gusts.kind()).isEqualTo(WarningKind.WARNING);
        assertThat(gusts.eventCode()).isEqualTo("52");
        assertThat(gusts.onset()).isEqualTo(Instant.parse("2026-12-18T09:08:00Z"));
        assertThat(gusts.expires()).isEqualTo(Instant.parse("2026-12-20T14:00:00Z"));
        assertThat(gusts.areaName()).isEqualTo("Bergen/TS");
        assertThat(gusts.warnCellId()).isEqualTo(809189113L);
        assertThat(gusts.headline()).isEqualTo("Amtliche WARNUNG vor STURMBÖEN");
        assertThat(gusts.instruction()).contains("Handlungsempfehlungen:").doesNotContain("\n");
        Warning ice = warnings.stream().filter(w -> w.event().equals("GLÄTTE")).findFirst().orElseThrow();
        assertThat(ice.group()).isEqualTo(WarningGroup.ICE);
        assertThat(ice.level()).isEqualTo(1);
    }

    @Test
    void anEmptyCollectionIsNoWarning() {
        assertThat(WarningFixtures.parse(WarningFixtures.EMPTY)).isEmpty();
    }

    @Test
    void testAndCancelMessagesAreDropped() {
        List<Warning> warnings = WarningFixtures.parse(WarningFixtures.DEMO);
        assertThat(warnings).extracting(Warning::event).doesNotContain("GEWITTER", "STARKREGEN");
        // eleven features: test and cancel dropped, the border duplicate is still there (the merger removes it)
        assertThat(warnings).hasSize(9);
    }

    @Test
    void severityGivesTheLevelAndThePreliminaryInformationIsRecognized() {
        List<Warning> warnings = WarningFixtures.parse(WarningFixtures.DEMO);
        assertThat(warnings).filteredOn(w -> w.event().equals("ORKANARTIGE BÖEN")).singleElement()
                .extracting(Warning::level).isEqualTo(3);
        assertThat(warnings).filteredOn(w -> w.event().equals("EXTREM ERGIEBIGER DAUERREGEN")).singleElement()
                .extracting(Warning::level).isEqualTo(4);
        Warning preliminary = warnings.stream().filter(w -> w.kind() == WarningKind.PRELIMINARY).findFirst()
                .orElseThrow();
        assertThat(preliminary.event()).isEqualTo("VORABINFORMATION ORKANBÖEN");
        assertThat(preliminary.group()).isEqualTo(WarningGroup.WIND);
        assertThat(WarningsParser.level("Unknown")).isEqualTo(1);
        assertThat(WarningsParser.level(null)).isEqualTo(1);
    }

    @Test
    void aWfsExceptionReportIsNotUsable() {
        byte[] xml = """
                <?xml version="1.0" encoding="UTF-8"?><ows:ExceptionReport version="2.0.0">
                <ows:Exception exceptionCode="InvalidParameterValue" locator="typeName">
                <ows:ExceptionText>Feature type dwd:Nope unknown</ows:ExceptionText></ows:Exception></ows:ExceptionReport>
                """.getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> WarningsParser.parse(xml)).isInstanceOf(WarningsParseException.class)
                .hasMessageContaining("exception report");
        assertThatThrownBy(() -> WarningsParser.parse("{\"type\":\"Feature\"}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(WarningsParseException.class);
        assertThatThrownBy(() -> WarningsParser.parse("[1,2]".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(WarningsParseException.class);
        assertThatThrownBy(() -> WarningsParser.parse(new byte[0])).isInstanceOf(WarningsParseException.class);
    }

    @Test
    void unusableFeaturesAreSkippedAndMissingTimesFallBack() throws Exception {
        String json = """
                {"type":"FeatureCollection","features":[
                 {"type":"Feature","properties":{"IDENTIFIER":"a","EVENT":"NEBEL","SEVERITY":"Minor",
                   "SENT":"2026-12-08T06:00:00Z","EFFECTIVE":"2026-12-08T06:05:00+01:00"}},
                 {"type":"Feature","properties":{"IDENTIFIER":"b","EVENT":"NEBEL"}},
                 {"type":"Feature","properties":{"EVENT":"NEBEL","ONSET":"2026-12-08T06:00:00Z"}},
                 {"type":"Feature","properties":{"IDENTIFIER":"c","EVENT":"NEBEL","ONSET":"2026-12-08T06:00:00Z",
                   "EXPIRES":"2026-12-08T05:00:00Z"}},
                 {"type":"Feature","properties":{"IDENTIFIER":"d","EVENT":"STARKE HITZE","ONSET":"x",
                   "SENT":"2026-12-08T06:00:00Z","WARNCELLID":"808125056"}},
                 "not an object", {"type":"Feature"}
                ]}""";
        List<Warning> warnings = WarningsParser.parse(json.getBytes(StandardCharsets.UTF_8));
        assertThat(warnings).extracting(Warning::id).containsExactly("a", "d");
        assertThat(warnings.get(0).onset()).isEqualTo(Instant.parse("2026-12-08T05:05:00Z"));
        assertThat(warnings.get(0).expires()).isNull();
        assertThat(warnings.get(1).kind()).isEqualTo(WarningKind.HEAT);
        assertThat(warnings.get(1).group()).isEqualTo(WarningGroup.HEAT);
        assertThat(warnings.get(1).onset()).isEqualTo(Instant.parse("2026-12-08T06:00:00Z"));
        assertThat(warnings.get(1).warnCellId()).isEqualTo(808125056L);
    }

    @Test
    void textsAreCleanedAndLimited() {
        assertThat(WarningsParser.clean("  Sturm\u202Eböen\u0007 \n\t mit  Orkan  ", 100)).isEqualTo("Sturmböen mit Orkan");
        assertThat(WarningsParser.clean("x".repeat(50), 10)).isEqualTo("xxxxxxxxxx…");
        assertThat(WarningsParser.clean(null, 10)).isEmpty();
    }

    @Test
    void theNumberOfFeaturesIsLimited() throws Exception {
        StringBuilder json = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        for (int i = 0; i < WarningsParser.MAX_FEATURES + 50; i++) {
            json.append(i == 0 ? "" : ",").append("{\"type\":\"Feature\",\"properties\":{\"IDENTIFIER\":\"id")
                    .append(i).append("\",\"EVENT\":\"FROST\",\"ONSET\":\"2026-12-08T06:00:00Z\"}}");
        }
        json.append("]}");
        assertThat(WarningsParser.parse(json.toString().getBytes(StandardCharsets.UTF_8)))
                .hasSize(WarningsParser.MAX_FEATURES);
    }

    @Test
    void theNestingDepthIsLimitedButBracketsInStringsDoNotCount() throws Exception {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> WarningsParser.checkDepth(
                "{\"a\":".repeat(WarningsParser.MAX_DEPTH + 1).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .isInstanceOf(WarningsParseException.class);
        String text = "{\"type\":\"FeatureCollection\",\"features\":[],\"x\":\"" + "[\\\"".repeat(1000) + "\"}";
        assertThat(WarningsParser.parse(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))).isEmpty();
    }
}
