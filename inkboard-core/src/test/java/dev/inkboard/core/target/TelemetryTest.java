package dev.inkboard.core.target;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TelemetryTest {

    @Test
    void validValuesAreKept() {
        Telemetry telemetry = Telemetry.parse("73", "1", "61", "5.16.2.1.1", "Paperwhite 3 (PW3)", "3600", "2");

        assertThat(telemetry).isEqualTo(new Telemetry(73, true, 61, "5.16.2.1.1", "Paperwhite 3 (PW3)", 3600L,
                2, null, null, null, null, null));
        assertThat(telemetry.isEmpty()).isFalse();
        assertThat(Telemetry.parse(null, null, null, null, null, null, null).isEmpty()).isTrue();
    }

    @Test
    void lenientForms() {
        assertThat(Telemetry.parseBattery(" 42 %")).isEqualTo(42);
        assertThat(Telemetry.parseBattery("0")).isZero();
        assertThat(Telemetry.parseBattery("100%")).isEqualTo(100);
        assertThat(Telemetry.parseCharging("true")).isTrue();
        assertThat(Telemetry.parseCharging("no")).isFalse();
        assertThat(Telemetry.percent("80")).isEqualTo(80);
        assertThat(Telemetry.percent("80%")).isEqualTo(80);
        assertThat(Telemetry.parseUptime("0")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "101", "-1", "1e2", "4 2", "0x10", "50.5", "١٢", "9999", "abc", "%"})
    void garbageBatteryIsIgnored(String value) {
        assertThat(Telemetry.parseBattery(value)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2", "maybe", "TRUE ", "on", "-1"})
    void garbageChargingIsIgnored(String value) {
        if ("TRUE ".equals(value)) {
            assertThat(Telemetry.parseCharging(value)).isTrue();
            return;
        }
        assertThat(Telemetry.parseCharging(value)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"-61", "101", "<script>", "a b", "x\ny", "good", "abcdefghijklmnopq"})
    void wifiIsAPercentage(String value) {
        assertThat(Telemetry.percent(value)).isNull();
    }

    @Test
    void theParametersOfTheCurrentFetchScriptAreReadByName() {
        java.util.Map<String, String> query = new java.util.HashMap<>();
        query.put("battery", "64");
        query.put("charging", "0");
        query.put("wifi", "88");
        query.put("fw", "5.16.2.1.1");
        query.put("model", "PW3");
        query.put("uptime", "86400");
        query.put("script", "1");
        query.put("temp", "-5");
        query.put("storage", "1024");
        query.put("mem", "128");
        query.put("sched", "1");
        query.put("last", "size");
        query.put("unknown", "whatever");

        assertThat(Telemetry.from(query)).isEqualTo(new Telemetry(64, false, 88, "5.16.2.1.1", "PW3", 86400L, 1, -5,
                1024L, 128L, true, "size"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"101", "-41", "1.5", "x", "", "99999"})
    void garbageTemperatureIsIgnored(String value) {
        assertThat(Telemetry.from(java.util.Map.of("temp", value)).temperature()).isNull();
    }

    @Test
    void garbageNewParametersAreLeftOut() {
        Telemetry telemetry = Telemetry.from(java.util.Map.of("storage", "-1", "mem", "1".repeat(13), "sched", "2",
                "script", "1.2", "last", "sideways"));

        assertThat(telemetry.isEmpty()).isTrue();
    }

    @Test
    void garbageTextsUptimeAndOverlongValuesAreIgnored() {
        Telemetry telemetry = Telemetry.parse("x".repeat(65), "1".repeat(65), "1".repeat(65),
                "5.16<script>", "PW3\r\nX-Injected: 1", "-5", "1;rm -rf");

        assertThat(telemetry.battery()).isNull();
        assertThat(telemetry.charging()).isNull();
        assertThat(telemetry.wifi()).isNull();
        assertThat(telemetry.firmware()).isNull();
        assertThat(telemetry.model()).isNull();
        assertThat(telemetry.uptimeSeconds()).isNull();
        assertThat(telemetry.script()).isNull();
        assertThat(Telemetry.parseUptime("999999999999")).as("more than ten years").isNull();
        assertThat(Telemetry.parse(null, null, null, "x".repeat(33), null, null, null).firmware()).isNull();
    }
}
