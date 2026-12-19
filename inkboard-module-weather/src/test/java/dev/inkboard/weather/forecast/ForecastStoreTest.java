package dev.inkboard.weather.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.TestFixtures;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.station.Station;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ForecastStoreTest {

    @TempDir
    Path dir;

    private static final CacheValidators V = new CacheValidators("\"6b1535a8-4697\"", "Sun, 06 Dec 2026 10:15:04 GMT");

    @Test
    void roundTripsTheFixtureExactly() throws IOException {
        ForecastStore store = new ForecastStore(dir);
        CachedForecast original = new CachedForecast(TestFixtures.q246Forecast(), V);

        store.save(original);
        CachedForecast loaded = store.load("q246").orElseThrow();

        assertThat(loaded).isEqualTo(original);
        assertThat(store.fileFor("Q246")).isEqualTo(dir.resolve("mosmix-forecast-Q246.tsv"));
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files).containsExactly(store.fileFor("Q246"));
        }
    }

    @Test
    void roundTripsNullsSpecialCharactersAndEmptyValidators() throws IOException {
        Station station = new Station("X104", "TAB\tNEW\nLINE \\ BACK", 52.5, 13.2, -3);
        ForecastStep empty = ForecastStep.builder(Instant.parse("2026-03-29T01:00:00Z")).build();
        ForecastStep full = ForecastStep.builder(Instant.parse("2026-03-29T02:00:00Z"))
                .temperatureC(-0.1).dewPointC(1e-9).windSpeedKmh(3.71).windGustKmh(100.0).windDirectionDeg(360.0)
                .cloudCoverPct(0.0).effectiveCloudCoverPct(100.0).weatherCode(95).precipitationMm(12.34)
                .snowRainEquivalentMm(0.05).sunshineSeconds(3600.0).precipitationProbabilityPct(99.0)
                .precipitationOccurrencePct(1.0).pressureHpa(1013.25).build();
        Forecast forecast = new Forecast(station, Instant.parse("2026-03-29T00:00:00Z"),
                Instant.parse("2026-03-29T00:30:12.345Z"), List.of(full, empty));
        CachedForecast original = new CachedForecast(forecast, CacheValidators.NONE);
        ForecastStore store = new ForecastStore(dir);

        store.save(original);

        assertThat(store.load("X104")).contains(original);
    }

    @Test
    void missingFileIsEmpty() {
        assertThat(new ForecastStore(dir).load("Q246")).isEmpty();
    }

    @Test
    void corruptFilesAreIgnored() throws IOException {
        ForecastStore store = new ForecastStore(dir);
        store.save(new CachedForecast(TestFixtures.q246Forecast(), V));
        String good = Files.readString(store.fileFor("Q246"));

        // cut inside a number of the last complete-looking line: every field still parses
        String cutInNumber = good.substring(0, good.lastIndexOf("\nend\t") - 2);
        for (String bad : List.of("", "garbage", good.replace("inkboard-mosmix-forecast\t1", "inkboard-mosmix-forecast\t2"),
                good.substring(0, good.length() / 2), cutInNumber, good.replace("\nend\t247", "\nend\t246"),
                good.replace("issued\t", "isued\t"), good.replace("2026-12-06T09:00:00Z", "yesterday"))) {
            Files.writeString(store.fileFor("Q246"), bad, StandardCharsets.UTF_8);
            assertThat(store.load("Q246")).as(bad.length() > 60 ? bad.substring(0, 60) : bad).isEmpty();
        }
    }

    @Test
    void fileOfAnotherStationUnderTheWrongNameIsIgnored() throws IOException {
        ForecastStore store = new ForecastStore(dir);
        store.save(new CachedForecast(TestFixtures.q246Forecast(), V));
        Files.move(store.fileFor("Q246"), store.fileFor("10389"));

        assertThat(store.load("10389")).isEmpty();
    }

    @Test
    void readsFilesWithUnknownOrMissingColumns() {
        String text = """
                inkboard-mosmix-forecast\t1
                station\tQ246\tNECKARWESTHEIM KKW\t49.03\t9.17\t180
                issued\t2026-12-06T09:00:00Z
                fetched\t2026-12-06T10:20:00Z
                future-meta\tsomething
                columns\ttime\ttemperatureC\tfutureColumn
                2026-12-06T10:00:00Z\t-1.8\t42
                end\t1
                """;
        CachedForecast cached = ForecastStore.deserialize(text);

        assertThat(cached.validators()).isEqualTo(CacheValidators.NONE);
        assertThat(cached.forecast().steps()).singleElement().satisfies(s -> {
            assertThat(s.temperatureC()).isEqualTo(-1.8);
            assertThat(s.windSpeedKmh()).isNull();
        });
    }

    @Test
    void escaping() {
        String s = "a\tb\nc\rd\\e";
        assertThat(ForecastStore.escape(s)).doesNotContain("\t", "\n", "\r");
        assertThat(ForecastStore.unescape(ForecastStore.escape(s))).isEqualTo(s);
        assertThat(ForecastStore.escape(null)).isEmpty();
    }
}
