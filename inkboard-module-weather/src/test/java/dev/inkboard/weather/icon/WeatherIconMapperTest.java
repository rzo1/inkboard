package dev.inkboard.weather.icon;

import static dev.inkboard.weather.icon.WeatherCondition.CLEAR;
import static dev.inkboard.weather.icon.WeatherCondition.CLOUDY;
import static dev.inkboard.weather.icon.WeatherCondition.DRIZZLE;
import static dev.inkboard.weather.icon.WeatherCondition.FOG;
import static dev.inkboard.weather.icon.WeatherCondition.HAIL;
import static dev.inkboard.weather.icon.WeatherCondition.MOSTLY_CLEAR;
import static dev.inkboard.weather.icon.WeatherCondition.OVERCAST;
import static dev.inkboard.weather.icon.WeatherCondition.PARTLY_CLOUDY;
import static dev.inkboard.weather.icon.WeatherCondition.RAIN_HEAVY;
import static dev.inkboard.weather.icon.WeatherCondition.RAIN_LIGHT;
import static dev.inkboard.weather.icon.WeatherCondition.SHOWERS;
import static dev.inkboard.weather.icon.WeatherCondition.SLEET;
import static dev.inkboard.weather.icon.WeatherCondition.SNOW;
import static dev.inkboard.weather.icon.WeatherCondition.SNOW_SHOWERS;
import static dev.inkboard.weather.icon.WeatherCondition.THUNDERSTORM;
import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.forecast.ForecastStep;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WeatherIconMapperTest {

    /** The codes MOSMIX actually emits (DWD ww table for MOSMIX) and a few others. */
    @ParameterizedTest(name = "ww {0} -> {1}")
    @CsvSource({
            "45, FOG", "49, FOG", "10, FOG", "28, FOG",
            "51, DRIZZLE", "53, DRIZZLE", "55, DRIZZLE", "20, DRIZZLE",
            "56, SLEET", "57, SLEET", "66, SLEET", "67, SLEET", "68, SLEET", "69, SLEET", "79, SLEET", "83, SLEET",
            "84, SLEET",
            "58, RAIN_LIGHT", "60, RAIN_LIGHT", "61, RAIN_LIGHT", "21, RAIN_LIGHT",
            "63, RAIN_HEAVY", "65, RAIN_HEAVY", "82, RAIN_HEAVY",
            "71, SNOW", "73, SNOW", "75, SNOW", "77, SNOW", "36, SNOW", "22, SNOW",
            "80, SHOWERS", "81, SHOWERS", "25, SHOWERS",
            "85, SNOW_SHOWERS", "86, SNOW_SHOWERS", "26, SNOW_SHOWERS",
            "87, HAIL", "89, HAIL", "90, HAIL", "27, HAIL",
            "95, THUNDERSTORM", "96, THUNDERSTORM", "99, THUNDERSTORM", "17, THUNDERSTORM", "29, THUNDERSTORM",
            "13, THUNDERSTORM", "91, THUNDERSTORM"
    })
    void significantWeatherDecidesRegardlessOfClouds(int ww, WeatherCondition expected) {
        assertThat(WeatherIconMapper.condition(ww, 0.0)).isEqualTo(expected);
        assertThat(WeatherIconMapper.condition(ww, 100.0)).isEqualTo(expected);
        assertThat(WeatherIconMapper.condition(ww, null)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} % -> {1}")
    @CsvSource({
            "0, CLEAR", "6, CLEAR", "7, MOSTLY_CLEAR", "18, MOSTLY_CLEAR", "43, MOSTLY_CLEAR",
            "44, PARTLY_CLOUDY", "62, PARTLY_CLOUDY", "81, PARTLY_CLOUDY", "82, CLOUDY", "93, CLOUDY",
            "94, OVERCAST", "100, OVERCAST", "-5, CLEAR", "120, OVERCAST"
    })
    void dryWeatherByCloudCoverInOktas(double cloud, WeatherCondition expected) {
        for (int ww = 0; ww <= 3; ww++) {
            assertThat(WeatherIconMapper.condition(ww, cloud)).isEqualTo(expected);
        }
        assertThat(WeatherIconMapper.condition(null, cloud)).isEqualTo(expected);
        assertThat(WeatherIconMapper.condition(14, cloud)).isEqualTo(expected);
    }

    @Test
    void dryWeatherWithoutCloudCoverFallsBackToTheCode() {
        assertThat(WeatherIconMapper.condition(0, null)).isEqualTo(CLEAR);
        assertThat(WeatherIconMapper.condition(1, null)).isEqualTo(MOSTLY_CLEAR);
        assertThat(WeatherIconMapper.condition(2, null)).isEqualTo(PARTLY_CLOUDY);
        assertThat(WeatherIconMapper.condition(3, null)).isEqualTo(OVERCAST);
        assertThat(WeatherIconMapper.condition(null, null)).isEqualTo(CLOUDY);
        assertThat(WeatherIconMapper.condition(null, Double.NaN)).isEqualTo(CLOUDY);
        assertThat(WeatherIconMapper.condition(150, null)).isEqualTo(CLOUDY);
    }

    @Test
    void everyCodeMapsToSomething() {
        Set<WeatherCondition> seen = EnumSet.noneOf(WeatherCondition.class);
        for (int ww = 0; ww <= 99; ww++) {
            seen.add(WeatherIconMapper.condition(ww, 50.0));
        }
        assertThat(seen).contains(FOG, DRIZZLE, RAIN_LIGHT, RAIN_HEAVY, SHOWERS, SLEET, SNOW, SNOW_SHOWERS,
                THUNDERSTORM, HAIL, PARTLY_CLOUDY);
    }

    @Test
    void nightVariantsOnlyWhereSunOrMoonIsShown() {
        assertThat(WeatherIconMapper.icon(0, 0.0, true)).isEqualTo(WeatherIcon.CLEAR_NIGHT);
        assertThat(WeatherIconMapper.icon(0, 0.0, false)).isEqualTo(WeatherIcon.CLEAR_DAY);
        assertThat(WeatherIconMapper.icon(1, 20.0, true)).isEqualTo(WeatherIcon.MOSTLY_CLEAR_NIGHT);
        assertThat(WeatherIconMapper.icon(2, 50.0, true)).isEqualTo(WeatherIcon.PARTLY_CLOUDY_NIGHT);
        assertThat(WeatherIconMapper.icon(80, 50.0, true)).isEqualTo(WeatherIcon.SHOWERS_NIGHT);
        assertThat(WeatherIconMapper.icon(85, 50.0, false)).isEqualTo(WeatherIcon.SNOW_SHOWERS_DAY);
        assertThat(WeatherIconMapper.icon(61, 100.0, true)).isEqualTo(WeatherIcon.RAIN_LIGHT);
        assertThat(WeatherIconMapper.icon(3, 100.0, true)).isEqualTo(WeatherIcon.OVERCAST);
        assertThat(WeatherIconMapper.icon(95, 100.0, true)).isEqualTo(WeatherIcon.THUNDERSTORM);
    }

    @Test
    void iconEnumIsConsistent() {
        for (WeatherCondition c : WeatherCondition.values()) {
            assertThat(WeatherIcon.of(c, false).condition()).isEqualTo(c);
            assertThat(WeatherIcon.of(c, false).isNight()).isFalse();
            assertThat(WeatherIcon.of(c, true).isNight()).isEqualTo(c.hasNightVariant());
        }
        assertThat(WeatherIcon.values()).hasSize(20);
    }

    @Test
    void forStepUsesTheSunPositionAndEffectiveCloudCover() {
        double lat = 52.52;
        double lon = 13.405;
        ForecastStep noon = ForecastStep.builder(Instant.parse("2026-12-21T11:00:00Z"))
                .weatherCode(0).cloudCoverPct(100.0).effectiveCloudCoverPct(0.0).build();
        ForecastStep midnight = ForecastStep.builder(Instant.parse("2026-12-21T23:00:00Z"))
                .weatherCode(0).cloudCoverPct(0.0).build();

        assertThat(WeatherIconMapper.forStep(noon, lat, lon)).isEqualTo(WeatherIcon.CLEAR_DAY);
        assertThat(WeatherIconMapper.forStep(midnight, lat, lon)).isEqualTo(WeatherIcon.CLEAR_NIGHT);
    }

    @Test
    void okta() {
        assertThat(WeatherIconMapper.okta(0)).isZero();
        assertThat(WeatherIconMapper.okta(12.5)).isEqualTo(1);
        assertThat(WeatherIconMapper.okta(50)).isEqualTo(4);
        assertThat(WeatherIconMapper.okta(100)).isEqualTo(8);
        assertThat(WeatherIconMapper.okta(250)).isEqualTo(8);
    }
}
