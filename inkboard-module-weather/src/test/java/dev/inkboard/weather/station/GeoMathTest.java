package dev.inkboard.weather.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class GeoMathTest {

    @Test
    void haversineKnownDistances() {
        assertThat(GeoMath.haversineKm(52.52, 13.405, 52.52, 13.405)).isZero();
        // Berlin - Munich, about 504 km great-circle
        assertThat(GeoMath.haversineKm(52.52, 13.405, 48.137, 11.575)).isCloseTo(504, within(3.0));
        // one degree of latitude is about 111.2 km
        assertThat(GeoMath.haversineKm(0, 0, 1, 0)).isCloseTo(111.19, within(0.05));
        // symmetric, across the date line
        assertThat(GeoMath.haversineKm(0, 179.5, 0, -179.5)).isCloseTo(111.19, within(0.05));
        // antipodes: half the circumference
        assertThat(GeoMath.haversineKm(0, 0, 0, 180)).isCloseTo(Math.PI * GeoMath.EARTH_RADIUS_KM, within(1e-6));
    }

    @Test
    void rejectsInvalidCoordinates() {
        assertThatThrownBy(() -> GeoMath.checkCoordinates(-90.1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeoMath.checkCoordinates(0, 180.5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeoMath.checkCoordinates(0, Double.NaN)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Station("10389", "X", 100, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Station("../x", "X", 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
