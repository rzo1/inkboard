package dev.inkboard.weather.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class UnitsTest {

    @Test
    void kelvinToCelsius() {
        assertThat(Units.kelvinToCelsius(273.15)).isZero();
        assertThat(Units.kelvinToCelsius(0)).isEqualTo(-273.15);
        assertThat(Units.kelvinToCelsius(373.15)).isCloseTo(100, within(1e-9));
        assertThat(Units.round2(Units.kelvinToCelsius(271.35))).isEqualTo(-1.8);
        assertThat(Units.round2(Units.kelvinToCelsius(268.75))).isEqualTo(-4.4);
    }

    @Test
    void metresPerSecondToKilometresPerHour() {
        assertThat(Units.msToKmh(0)).isZero();
        assertThat(Units.msToKmh(10)).isCloseTo(36, within(1e-9));
        assertThat(Units.msToKmh(1)).isEqualTo(3.6);
        assertThat(Units.round2(Units.msToKmh(1.03))).isEqualTo(3.71);
    }

    @Test
    void pascalToHectopascal() {
        assertThat(Units.paToHpa(101325)).isEqualTo(1013.25);
        assertThat(Units.paToHpa(104070)).isEqualTo(1040.7);
    }

    @Test
    void precipitationAndSunshine() {
        assertThat(Units.kgPerSquareMetreToMm(0.3)).isEqualTo(0.3);
        assertThat(Units.secondsToHours(3600)).isEqualTo(1.0);
        assertThat(Units.secondsToHours(2820)).isCloseTo(0.7833, within(1e-4));
    }

    @Test
    void round2RemovesBinaryNoise() {
        assertThat(271.35 - 273.15).isNotEqualTo(-1.8);
        assertThat(Units.round2(271.35 - 273.15)).isEqualTo(-1.8);
        assertThat(Units.round2(-0.004)).isEqualTo(-0.0);
        assertThat(Units.round2(2.345)).isEqualTo(2.35);
    }
}
