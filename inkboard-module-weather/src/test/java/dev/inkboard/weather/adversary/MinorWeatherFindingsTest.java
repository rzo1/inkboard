package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.forecast.CachedForecast;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastCache;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.ForecastSource;
import dev.inkboard.weather.forecast.ForecastStep;
import dev.inkboard.weather.forecast.MosmixDocument;
import dev.inkboard.weather.forecast.MosmixKmlParser;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.forecast.Units;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.MutableClock;
import dev.inkboard.weather.station.Station;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M3 pre-work (MINOR, therefore opt-in: {@code mvn -pl inkboard-module-weather -am verify
 * -Dinkboard.adversary.minor=true}).
 */
class MinorWeatherFindingsTest {

    private static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");

    /**
     * RefreshPolicy guards against a clock that jumped backwards only on the success path. After a failed
     * attempt, {@code now < lastAttempt + retry} stays true for as long as the clock is behind, so a backward
     * jump of a day suppresses every retry for a day (stale / missing data for that long).
     */
    @Test
    void clockGoingBackwardsAfterAFailureStillRetries() {
        RefreshPolicy p = RefreshPolicy.defaults();
        Instant failedAt = T0.plus(Duration.ofHours(1));
        assertThat(p.refreshDue(T0, failedAt, true, failedAt.minus(Duration.ofHours(24))))
                .as("retry after a failure must not be suppressed by a clock that went back 24 h")
                .isTrue();
        assertThat(p.refreshDue(null, failedAt, true, failedAt.minus(Duration.ofHours(24)))).isTrue();
    }

    /**
     * Staleness looks only at fetchedAt, which every HTTP 304 moves to "now". If DWD keeps serving the same
     * LATEST file (production outage), the snapshot is FRESH forever although the run is days old and the
     * forecast may have run out entirely ({@code WeatherViews.current} is then empty while the status says
     * FRESH).
     */
    @Test
    void forecastFromAnOldRunIsNotReportedFresh() {
        MutableClock clock = new MutableClock(T0);
        Station station = new Station("Q246", "NECKARWESTHEIM KKW", 49.0333, 9.1667, 180);
        Instant issued = T0.minus(Duration.ofDays(12));
        List<ForecastStep> steps = new ArrayList<>();
        for (int i = 1; i <= 240; i++) {
            steps.add(ForecastStep.builder(issued.plus(Duration.ofHours(i))).temperatureC(1.0).build());
        }
        // every call: "304 Not Modified", i.e. the old run with a new fetchedAt
        ForecastSource notModified = (s, prev) -> new CachedForecast(
                new Forecast(station, issued, clock.instant(), steps), new CacheValidators("\"x\"", null));
        ForecastCache cache = new ForecastCache(notModified, null, RefreshPolicy.defaults(), clock);

        ForecastSnapshot snapshot = cache.refresh(station);

        assertThat(snapshot.status())
                .as("a 12-day-old MOSMIX run whose last step is in the past must not be FRESH")
                .isNotEqualTo(ForecastSnapshot.Status.FRESH);
    }

    /**
     * Units.round2 is {@code Math.round(v * 100) / 100.0}: for |v| above about 9.2e16 the long saturates, so a
     * garbage value such as {@code 1e300} K becomes 9.2e16 °C instead of being rejected. The parser has no
     * plausibility ranges at all (negative cloud cover, ww 61.6 rounded to the non-existent code 62 are kept).
     */
    @Test
    void absurdValuesAreRejectedNotSilentlyMangled() throws Exception {
        assertThat(Units.round2(1e300)).as("round2 must not saturate").isEqualTo(1e300);
        String kml = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>"
                + "<kml:kml xmlns:dwd=\"" + MosmixKmlParser.DWD_NS + "\" xmlns:kml=\"" + MosmixKmlParser.KML_NS + "\">"
                + "<kml:Document><kml:ExtendedData><dwd:ProductDefinition>"
                + "<dwd:IssueTime>2026-12-06T09:00:00.000Z</dwd:IssueTime><dwd:ForecastTimeSteps>"
                + "<dwd:TimeStep>2026-12-06T10:00:00.000Z</dwd:TimeStep></dwd:ForecastTimeSteps>"
                + "</dwd:ProductDefinition></kml:ExtendedData><kml:Placemark><kml:name>Q246</kml:name>"
                + "<kml:ExtendedData>"
                + "<dwd:Forecast dwd:elementName=\"TTT\"><dwd:value>1e300</dwd:value></dwd:Forecast>"
                + "<dwd:Forecast dwd:elementName=\"N\"><dwd:value>-50</dwd:value></dwd:Forecast>"
                + "<dwd:Forecast dwd:elementName=\"ww\"><dwd:value>61.6</dwd:value></dwd:Forecast>"
                + "</kml:ExtendedData></kml:Placemark></kml:Document></kml:kml>";
        MosmixDocument doc = MosmixKmlParser.parse(kml.getBytes(StandardCharsets.ISO_8859_1));
        ForecastStep step = doc.steps().getFirst();
        assertThat(step.temperatureC()).as("1e300 K is not a temperature").isNull();
        assertThat(step.cloudCoverPct()).as("-50 %% cloud cover").isNull();
        assertThat(step.weatherCode()).as("ww 61.6 is not a code").isNull();
    }
}
