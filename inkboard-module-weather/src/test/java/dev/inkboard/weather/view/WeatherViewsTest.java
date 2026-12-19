package dev.inkboard.weather.view;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.TestFixtures;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastStep;
import dev.inkboard.weather.icon.WeatherIcon;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.sun.SolarPosition;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class WeatherViewsTest {

    private static final ZoneId BERLIN = WeatherViews.BERLIN;
    private static final Station LAUFFEN_AREA = new Station("Q246", "NECKARWESTHEIM KKW", 49.0333, 9.1667, 180);

    private final Forecast fixture = TestFixtures.q246Forecast();

    @Test
    void currentIsTheClosestStep() {
        assertThat(WeatherViews.current(fixture, Instant.parse("2026-12-06T13:20:00Z"))).get()
                .extracting(ForecastStep::time).isEqualTo(Instant.parse("2026-12-06T13:00:00Z"));
        assertThat(WeatherViews.current(fixture, Instant.parse("2026-12-06T13:40:00Z"))).get()
                .extracting(ForecastStep::time).isEqualTo(Instant.parse("2026-12-06T14:00:00Z"));
        // exactly between two steps: the earlier one
        assertThat(WeatherViews.current(fixture, Instant.parse("2026-12-06T13:30:00Z"))).get()
                .extracting(ForecastStep::time).isEqualTo(Instant.parse("2026-12-06T13:00:00Z"));
        // before the first step, within 90 minutes
        assertThat(WeatherViews.current(fixture, Instant.parse("2026-12-06T09:00:00Z"))).get()
                .extracting(ForecastStep::time).isEqualTo(Instant.parse("2026-12-06T10:00:00Z"));
    }

    @Test
    void currentIsEmptyWhenTheForecastDoesNotCoverNow() {
        assertThat(WeatherViews.current(fixture, Instant.parse("2026-12-06T08:29:00Z"))).isEmpty();
        assertThat(WeatherViews.current(fixture, Instant.parse("2026-12-16T17:31:00Z"))).isEmpty();
        assertThat(WeatherViews.current(withSteps(List.of()), Instant.parse("2026-12-06T10:00:00Z"))).isEmpty();
    }

    @Test
    void hourlyStripHasTheNextHoursInLocalTime() {
        List<HourlyEntry> strip = WeatherViews.hourly(fixture, Instant.parse("2026-12-06T13:20:00Z"), 6);

        assertThat(strip).hasSize(6);
        assertThat(strip).extracting(e -> e.localTime().toLocalTime())
                .containsExactly(LocalTime.of(15, 0), LocalTime.of(16, 0), LocalTime.of(17, 0), LocalTime.of(18, 0),
                        LocalTime.of(19, 0), LocalTime.of(20, 0));
        assertThat(strip).allMatch(e -> e.localTime().getZone().equals(BERLIN));
        // ww 0 with Neff 24 % (2 oktas): mostly clear; sunset in December is about 16:30 local
        assertThat(strip.getFirst().icon()).isEqualTo(WeatherIcon.MOSTLY_CLEAR_DAY);
        assertThat(strip.getLast().icon()).isEqualTo(WeatherIcon.MOSTLY_CLEAR_NIGHT);
    }

    @Test
    void hourlyStripStartsStrictlyAfterNowAndStopsAtTheEnd() {
        List<HourlyEntry> exact = WeatherViews.hourly(fixture, Instant.parse("2026-12-06T13:00:00Z"), 2);
        assertThat(exact.getFirst().step().time()).isEqualTo(Instant.parse("2026-12-06T14:00:00Z"));

        assertThat(WeatherViews.hourly(fixture, Instant.parse("2026-12-16T14:30:00Z"), 12)).hasSize(2);
        assertThat(WeatherViews.hourly(fixture, Instant.parse("2026-12-06T13:00:00Z"), 0)).isEmpty();
        assertThat(WeatherViews.hourly(fixture, Instant.parse("2026-12-06T13:00:00Z"), 3, ZoneId.of("UTC")))
                .extracting(e -> e.localTime().getHour()).containsExactly(14, 15, 16);
    }

    @Test
    void dailySummaryOfTheFixture() {
        // values cross-checked against the raw KML with an independent script
        List<DaySummary> days = WeatherViews.daily(fixture, Instant.parse("2026-12-06T13:20:00Z"), 7);

        assertThat(days).extracting(DaySummary::date).containsExactly(LocalDate.of(2026, 12, 6),
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9),
                LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 12));

        DaySummary today = days.getFirst();
        assertThat(today.hoursCovered()).isEqualTo(14);
        assertThat(today.complete()).isFalse();
        assertThat(today.minTemperatureC()).isEqualTo(-4.4);
        assertThat(today.maxTemperatureC()).isEqualTo(0.7);
        assertThat(today.sunshineHours()).isEqualTo(4.5);
        assertThat(today.precipitationMm()).isEqualTo(0.0);
        assertThat(today.maxPrecipitationProbabilityPct()).isEqualTo(2);
        assertThat(today.dominantWeatherCode()).isZero();

        DaySummary foggy = days.get(1);
        assertThat(foggy.minTemperatureC()).isEqualTo(-5.7);
        assertThat(foggy.maxTemperatureC()).isEqualTo(-1.1);
        assertThat(foggy.dominantWeatherCode()).isEqualTo(49); // 5 hours of fog
        assertThat(foggy.icon()).isEqualTo(WeatherIcon.FOG);
        assertThat(foggy.complete()).isTrue();

        // 3 hours of fog only: not dominant, overcast (ww 3) is
        assertThat(days.get(2).dominantWeatherCode()).isEqualTo(3);
        assertThat(days.get(2).maxPrecipitationProbabilityPct()).isEqualTo(21);

        DaySummary rainy = days.get(3);
        assertThat(rainy.precipitationMm()).isEqualTo(7.0);
        assertThat(rainy.maxPrecipitationProbabilityPct()).isEqualTo(60);
        assertThat(rainy.dominantWeatherCode()).isEqualTo(61);
        assertThat(rainy.sunshineHours()).isEqualTo(0.0);
        assertThat(rainy.minTemperatureC()).isEqualTo(0.5);
        assertThat(rainy.maxTemperatureC()).isEqualTo(5.6);
        assertThat(rainy.icon()).isEqualTo(WeatherIcon.RAIN_LIGHT);

        assertThat(days.get(4).precipitationMm()).isEqualTo(9.4);
        assertThat(days.get(4).maxPrecipitationProbabilityPct()).isEqualTo(68);
    }

    @Test
    void dailyStopsAtTheEndOfTheForecast() {
        List<DaySummary> days = WeatherViews.daily(fixture, Instant.parse("2026-12-15T08:00:00Z"), 5);

        assertThat(days).extracting(DaySummary::date).containsExactly(LocalDate.of(2026, 12, 15),
                LocalDate.of(2026, 12, 16));
        assertThat(days.getLast().hoursCovered()).isEqualTo(17);
        assertThat(days.getLast().minTemperatureC()).isEqualTo(-1.5);
        assertThat(days.getLast().maxTemperatureC()).isEqualTo(4.3);
        assertThat(WeatherViews.daily(fixture, Instant.parse("2026-12-15T08:00:00Z"), 0)).isEmpty();
    }

    @Test
    void precipitationOfTheHourEndingAtMidnightBelongsToThePreviousDay() {
        // steps at 23:00 and 00:00 local (CET = UTC+1), each 1 mm in the hour before
        Forecast f = withSteps(List.of(
                step("2026-12-09T22:00:00Z", s -> s.precipitationMm(1.0).temperatureC(1.0)),
                step("2026-12-09T23:00:00Z", s -> s.precipitationMm(1.0).temperatureC(2.0)),
                step("2026-12-10T00:00:00Z", s -> s.precipitationMm(1.0).temperatureC(3.0))));

        DaySummary dec9 = WeatherViews.summarize(f, LocalDate.of(2026, 12, 9), BERLIN);
        DaySummary dec10 = WeatherViews.summarize(f, LocalDate.of(2026, 12, 10), BERLIN);

        assertThat(dec9.precipitationMm()).isEqualTo(2.0);
        assertThat(dec9.hoursCovered()).isEqualTo(2);
        assertThat(dec9.maxTemperatureC()).isEqualTo(1.0); // the 00:00 temperature is the next day's
        assertThat(dec10.precipitationMm()).isEqualTo(1.0);
        assertThat(dec10.minTemperatureC()).isEqualTo(2.0);
    }

    @Test
    void springForwardDayHas23Hours() {
        // 2026-03-29: 02:00 CET -> 03:00 CEST; local day = 2026-03-28T23:00Z .. 2026-03-29T22:00Z
        Forecast f = hourlyForecast(Instant.parse("2026-03-28T12:00:00Z"), 60, i -> 1.0);

        DaySummary day = WeatherViews.summarize(f, LocalDate.of(2026, 3, 29), BERLIN);

        assertThat(day.hoursInDay()).isEqualTo(23);
        assertThat(day.hoursCovered()).isEqualTo(23);
        assertThat(day.complete()).isTrue();
        assertThat(day.precipitationMm()).isEqualTo(23.0);
        assertThat(day.sunshineHours()).isEqualTo(23.0);
        assertThat(WeatherViews.summarize(f, LocalDate.of(2026, 3, 28), BERLIN).hoursInDay()).isEqualTo(24);
    }

    @Test
    void fallBackDayHas25Hours() {
        // 2026-10-25: 03:00 CEST -> 02:00 CET; local day = 2026-10-24T22:00Z .. 2026-10-25T23:00Z
        Forecast f = hourlyForecast(Instant.parse("2026-10-24T12:00:00Z"), 60, i -> 1.0);

        DaySummary day = WeatherViews.summarize(f, LocalDate.of(2026, 10, 25), BERLIN);

        assertThat(day.hoursInDay()).isEqualTo(25);
        assertThat(day.hoursCovered()).isEqualTo(25);
        assertThat(day.precipitationMm()).isEqualTo(25.0);
        // temperatures: 25 instants from 22:00Z to 22:00Z+24h (exclusive end)
        assertThat(day.minTemperatureC()).isEqualTo(10.0);
        assertThat(day.maxTemperatureC()).isEqualTo(34.0);
    }

    @Test
    void dailyUsesTheLocalDateOfNow() {
        Forecast f = hourlyForecast(Instant.parse("2026-12-09T12:00:00Z"), 48, i -> 0.0);
        // 23:30 UTC on Dec 9 is already Dec 10 in Berlin
        assertThat(WeatherViews.daily(f, Instant.parse("2026-12-09T23:30:00Z"), 1)).singleElement()
                .extracting(DaySummary::date).isEqualTo(LocalDate.of(2026, 12, 10));
    }

    @Test
    void dominantWeatherCodeRules() {
        assertThat(WeatherViews.dominantWeatherCode(List.of())).isNull();
        // highest code that lasts at least two hours
        assertThat(WeatherViews.dominantWeatherCode(List.of(61, 61, 61, 95, 3, 3))).isEqualTo(61);
        assertThat(WeatherViews.dominantWeatherCode(List.of(61, 95, 95, 3))).isEqualTo(95);
        // nothing lasts two hours: the highest non-fog code
        assertThat(WeatherViews.dominantWeatherCode(List.of(3, 3, 3, 3, 3, 61, 45))).isEqualTo(61);
        // fog needs four hours
        assertThat(WeatherViews.dominantWeatherCode(List.of(45, 45, 45, 1, 1, 0))).isEqualTo(1);
        assertThat(WeatherViews.dominantWeatherCode(List.of(45, 45, 45, 45, 1, 1))).isEqualTo(45);
        assertThat(WeatherViews.dominantWeatherCode(List.of(45, 45, 45, 45, 61, 61))).isEqualTo(61);
        // dry: the most frequent, ties to the higher
        assertThat(WeatherViews.dominantWeatherCode(List.of(0, 0, 0, 3))).isZero();
        assertThat(WeatherViews.dominantWeatherCode(List.of(0, 0, 2, 2))).isEqualTo(2);
        assertThat(WeatherViews.dominantWeatherCode(List.of(45))).isNull();
    }

    @Test
    void daySummaryMeanCloudCoverUsesDaylightHours() {
        // night hours overcast, daylight hours clear
        Forecast f = hourlyForecast(Instant.parse("2026-12-09T23:00:00Z"), 24, i -> 0.0);
        List<ForecastStep> steps = new ArrayList<>();
        for (ForecastStep s : f.steps()) {
            boolean day = SolarPosition.isDaylight(LAUFFEN_AREA.latitude(), LAUFFEN_AREA.longitude(), s.time());
            steps.add(s.toBuilder().effectiveCloudCoverPct(day ? 0.0 : 100.0).weatherCode(day ? 0 : 3).build());
        }
        DaySummary summary = WeatherViews.summarize(withSteps(steps), LocalDate.of(2026, 12, 10), BERLIN);

        assertThat(summary.meanCloudCoverPct()).isZero();
        assertThat(summary.icon()).isEqualTo(WeatherIcon.CLEAR_DAY);
    }

    @Test
    void emptyDayHasNullValues() {
        DaySummary empty = WeatherViews.summarize(fixture, LocalDate.of(2027, 1, 1), BERLIN);
        assertThat(empty.hoursCovered()).isZero();
        assertThat(empty.minTemperatureC()).isNull();
        assertThat(empty.precipitationMm()).isNull();
        assertThat(empty.maxPrecipitationProbabilityPct()).isNull();
        assertThat(empty.dominantWeatherCode()).isNull();
        assertThat(empty.sunshineHours()).isNull();
        assertThat(empty.meanCloudCoverPct()).isNull();
        assertThat(empty.icon()).isEqualTo(WeatherIcon.CLOUDY);
    }

    /** Hourly steps from {@code start}: temperature = index, precipitation and sunshine (1 h) per step. */
    private static Forecast hourlyForecast(Instant start, int count, Function<Integer, Double> precipitation) {
        List<ForecastStep> steps = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            steps.add(ForecastStep.builder(start.plus(Duration.ofHours(i)))
                    .temperatureC((double) i)
                    .precipitationMm(precipitation.apply(i))
                    .sunshineSeconds(3600.0)
                    .build());
        }
        return withSteps(steps);
    }

    private static ForecastStep step(String time, Function<ForecastStep.Builder, ForecastStep.Builder> f) {
        return f.apply(ForecastStep.builder(Instant.parse(time))).build();
    }

    private static Forecast withSteps(List<ForecastStep> steps) {
        return new Forecast(LAUFFEN_AREA, Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z"),
                steps);
    }
}
