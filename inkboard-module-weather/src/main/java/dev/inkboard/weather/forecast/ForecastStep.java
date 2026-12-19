package dev.inkboard.weather.forecast;

import java.time.Instant;
import java.util.Objects;

/**
 * One hourly MOSMIX forecast step, already in display units. Every value may be {@code null} = missing
 * (element absent in the file or {@code -}).
 *
 * <p>Values marked "last hour" refer to the hour <i>ending</i> at {@link #time()} (MOSMIX convention).
 *
 * @param time                        valid time (UTC instant)
 * @param temperatureC                TTT, 2 m temperature [°C]
 * @param dewPointC                   Td, 2 m dew point [°C]
 * @param windSpeedKmh                FF, mean wind speed [km/h]
 * @param windGustKmh                 FX1, maximum gust in the last hour [km/h]
 * @param windDirectionDeg            DD, wind direction [0..360°], where the wind comes from
 * @param cloudCoverPct               N, total cloud cover [%]
 * @param effectiveCloudCoverPct      Neff, effective cloud cover [%]
 * @param weatherCode                 ww, significant weather (WMO 4677 present-weather code)
 * @param precipitationMm             RR1c, precipitation in the last hour, consistent with ww [mm]
 * @param snowRainEquivalentMm        RRS1c, snow-rain equivalent in the last hour [mm]
 * @param sunshineSeconds             SunD1, sunshine duration in the last hour [s]
 * @param precipitationProbabilityPct R101, probability of precipitation &gt; 0.1 mm in the last hour [%]
 * @param precipitationOccurrencePct  wwP, probability of any precipitation in the last hour [%]
 * @param pressureHpa                 PPPP, surface pressure reduced to sea level [hPa]
 */
public record ForecastStep(
        Instant time,
        Double temperatureC,
        Double dewPointC,
        Double windSpeedKmh,
        Double windGustKmh,
        Double windDirectionDeg,
        Double cloudCoverPct,
        Double effectiveCloudCoverPct,
        Integer weatherCode,
        Double precipitationMm,
        Double snowRainEquivalentMm,
        Double sunshineSeconds,
        Double precipitationProbabilityPct,
        Double precipitationOccurrencePct,
        Double pressureHpa) {

    public ForecastStep {
        Objects.requireNonNull(time, "time");
    }

    /** Cloud cover for icons: effective cloud cover (Neff) if present, else total cloud cover (N). */
    public Double iconCloudCoverPct() {
        return effectiveCloudCoverPct != null ? effectiveCloudCoverPct : cloudCoverPct;
    }

    /** Precipitation probability for display: R101 (&gt; 0.1 mm) if present, else wwP. */
    public Double displayPrecipitationProbabilityPct() {
        return precipitationProbabilityPct != null ? precipitationProbabilityPct : precipitationOccurrencePct;
    }

    public static Builder builder(Instant time) {
        return new Builder(time);
    }

    public Builder toBuilder() {
        return new Builder(time)
                .temperatureC(temperatureC).dewPointC(dewPointC)
                .windSpeedKmh(windSpeedKmh).windGustKmh(windGustKmh).windDirectionDeg(windDirectionDeg)
                .cloudCoverPct(cloudCoverPct).effectiveCloudCoverPct(effectiveCloudCoverPct)
                .weatherCode(weatherCode).precipitationMm(precipitationMm).snowRainEquivalentMm(snowRainEquivalentMm)
                .sunshineSeconds(sunshineSeconds).precipitationProbabilityPct(precipitationProbabilityPct)
                .precipitationOccurrencePct(precipitationOccurrencePct).pressureHpa(pressureHpa);
    }

    /** Builder, mainly for tests and the cache reader. Unset values stay {@code null}. */
    public static final class Builder {
        private final Instant time;
        private Double temperatureC;
        private Double dewPointC;
        private Double windSpeedKmh;
        private Double windGustKmh;
        private Double windDirectionDeg;
        private Double cloudCoverPct;
        private Double effectiveCloudCoverPct;
        private Integer weatherCode;
        private Double precipitationMm;
        private Double snowRainEquivalentMm;
        private Double sunshineSeconds;
        private Double precipitationProbabilityPct;
        private Double precipitationOccurrencePct;
        private Double pressureHpa;

        private Builder(Instant time) {
            this.time = Objects.requireNonNull(time, "time");
        }

        public Builder temperatureC(Double v) {
            temperatureC = v;
            return this;
        }

        public Builder dewPointC(Double v) {
            dewPointC = v;
            return this;
        }

        public Builder windSpeedKmh(Double v) {
            windSpeedKmh = v;
            return this;
        }

        public Builder windGustKmh(Double v) {
            windGustKmh = v;
            return this;
        }

        public Builder windDirectionDeg(Double v) {
            windDirectionDeg = v;
            return this;
        }

        public Builder cloudCoverPct(Double v) {
            cloudCoverPct = v;
            return this;
        }

        public Builder effectiveCloudCoverPct(Double v) {
            effectiveCloudCoverPct = v;
            return this;
        }

        public Builder weatherCode(Integer v) {
            weatherCode = v;
            return this;
        }

        public Builder precipitationMm(Double v) {
            precipitationMm = v;
            return this;
        }

        public Builder snowRainEquivalentMm(Double v) {
            snowRainEquivalentMm = v;
            return this;
        }

        public Builder sunshineSeconds(Double v) {
            sunshineSeconds = v;
            return this;
        }

        public Builder precipitationProbabilityPct(Double v) {
            precipitationProbabilityPct = v;
            return this;
        }

        public Builder precipitationOccurrencePct(Double v) {
            precipitationOccurrencePct = v;
            return this;
        }

        public Builder pressureHpa(Double v) {
            pressureHpa = v;
            return this;
        }

        public ForecastStep build() {
            return new ForecastStep(time, temperatureC, dewPointC, windSpeedKmh, windGustKmh, windDirectionDeg,
                    cloudCoverPct, effectiveCloudCoverPct, weatherCode, precipitationMm, snowRainEquivalentMm,
                    sunshineSeconds, precipitationProbabilityPct, precipitationOccurrencePct, pressureHpa);
        }
    }
}
