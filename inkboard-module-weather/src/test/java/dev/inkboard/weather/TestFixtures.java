package dev.inkboard.weather;

import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.MosmixForecastSource;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.station.StationCatalog;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;

/**
 * Test fixtures: real DWD Open Data files (Quelle: Deutscher Wetterdienst), downloaded 2026-12-06 and trimmed,
 * see {@code src/test/resources/dwd/SOURCE.md}.
 */
public final class TestFixtures {

    public static final String CATALOG = "/dwd/mosmix_stationskatalog.cfg";
    public static final String KMZ_Q246 = "/dwd/MOSMIX_L_LATEST_Q246.kmz";
    /** Fetch time used for the fixture forecast. */
    public static final Instant FETCHED_AT = Instant.parse("2026-12-06T10:20:00Z");

    private TestFixtures() {
    }

    public static byte[] bytes(String resource) {
        try (InputStream in = TestFixtures.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("missing test resource " + resource);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static StationCatalog catalog() {
        return StationCatalog.parse(bytes(CATALOG));
    }

    /** Neckarwestheim, the MOSMIX station nearest to Lauffen am Neckar. */
    public static Station q246() {
        return catalog().byId("Q246").orElseThrow();
    }

    public static Forecast q246Forecast() {
        try {
            return MosmixForecastSource.parse(q246(), bytes(KMZ_Q246), FETCHED_AT);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
