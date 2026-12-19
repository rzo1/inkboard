package dev.inkboard.weather.forecast;

import dev.inkboard.weather.dwd.DwdEndpoints;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchResult;
import dev.inkboard.weather.http.HttpFetcher;
import dev.inkboard.weather.station.Station;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Function;

/**
 * Downloads {@code MOSMIX_L_LATEST_{ID}.kmz}, unzips it with limits and parses it. Sends the validators of
 * the previous download, so an unchanged file costs one HTTP 304.
 */
public final class MosmixForecastSource implements ForecastSource {

    private final HttpFetcher fetcher;
    private final Function<String, URI> uriForStation;
    private final Clock clock;

    /** Source for the real DWD URLs. */
    public MosmixForecastSource(HttpFetcher fetcher, Clock clock) {
        this(fetcher, DwdEndpoints::mosmixLatest, clock);
    }

    public MosmixForecastSource(HttpFetcher fetcher, Function<String, URI> uriForStation, Clock clock) {
        this.fetcher = Objects.requireNonNull(fetcher, "fetcher");
        this.uriForStation = Objects.requireNonNull(uriForStation, "uriForStation");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public CachedForecast fetch(Station station, CachedForecast previous) throws IOException {
        Objects.requireNonNull(station, "station");
        boolean previousUsable = previous != null && previous.forecast().station().id().equals(station.id());
        CacheValidators validators = previousUsable ? previous.validators() : CacheValidators.NONE;
        FetchResult result = fetcher.fetch(uriForStation.apply(station.id()), validators);
        Instant now = clock.instant();
        return switch (result) {
            case FetchResult.NotModified notModified -> {
                if (!previousUsable) {
                    throw new IOException("HTTP 304 without a cached forecast for station " + station.id());
                }
                yield new CachedForecast(previous.forecast().withFetchedAt(now), notModified.validators());
            }
            case FetchResult.Body body -> new CachedForecast(parse(station, body.content(), now), body.validators());
        };
    }

    /**
     * Unzips and parses a KMZ for {@code station}.
     *
     * @throws MosmixParseException if the file is broken or belongs to a different station
     */
    public static Forecast parse(Station station, byte[] kmz, Instant fetchedAt) throws MosmixParseException {
        MosmixDocument doc = MosmixKmlParser.parse(KmzReader.extractKml(kmz));
        if (!doc.stationId().equalsIgnoreCase(station.id())) {
            throw new MosmixParseException("KMZ is for station " + doc.stationId() + ", expected " + station.id());
        }
        try {
            return new Forecast(station, doc.issueTime(), fetchedAt, doc.steps());
        } catch (IllegalArgumentException e) {
            throw new MosmixParseException("Inconsistent MOSMIX file: " + e.getMessage(), e);
        }
    }
}
