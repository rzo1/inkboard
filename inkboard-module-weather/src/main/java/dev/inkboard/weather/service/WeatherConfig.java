package dev.inkboard.weather.service;

import dev.inkboard.weather.dwd.DwdEndpoints;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Operational settings of the weather module from MicroProfile Config (system property or environment
 * variable). They are not functional configuration (that lives in the database and the web UI): the DWD
 * locations only change for tests (a local stub server) or if DWD moves its files, and the scheduler tick only
 * for tests.
 *
 * <ul>
 *   <li>{@value #MOSMIX_BASE_URL} ({@code INKBOARD_WEATHER_MOSMIX_BASE_URL}): base of the per-station MOSMIX_L
 *       files, default {@link DwdEndpoints#MOSMIX_L_SINGLE_STATIONS}; the file of a station is
 *       {@code <base><ID>/kml/MOSMIX_L_LATEST_<ID>.kmz}.</li>
 *   <li>{@value #CATALOG_URL} ({@code INKBOARD_WEATHER_CATALOG_URL}): the MOSMIX station catalog, default
 *       {@link DwdEndpoints#STATION_CATALOG}.</li>
 *   <li>{@value #TICK_SECONDS}: how often the background scheduler checks what is due, default
 *       {@value #DEFAULT_TICK_SECONDS} s (a check costs no request unless a refresh is due).</li>
 *   <li>{@value #INITIAL_DELAY_SECONDS}: delay of the first check after the start, default
 *       {@value #DEFAULT_INITIAL_DELAY_SECONDS} s.</li>
 * </ul>
 */
@ApplicationScoped
public class WeatherConfig {

    public static final String MOSMIX_BASE_URL = "inkboard.weather.mosmix.base-url";
    public static final String CATALOG_URL = "inkboard.weather.catalog.url";
    public static final String TICK_SECONDS = "inkboard.weather.scheduler.tick-seconds";
    public static final String INITIAL_DELAY_SECONDS = "inkboard.weather.scheduler.initial-delay-seconds";

    static final int DEFAULT_TICK_SECONDS = 60;
    static final int DEFAULT_INITIAL_DELAY_SECONDS = 5;

    private String mosmixBase;
    private URI catalogUri;
    private Duration tick;
    private Duration initialDelay;

    @PostConstruct
    void init() {
        Function<String, Optional<String>> lookup = WeatherConfig::lookup;
        mosmixBase = mosmixBase(lookup.apply(MOSMIX_BASE_URL).orElse(DwdEndpoints.MOSMIX_L_SINGLE_STATIONS));
        catalogUri = httpUri(lookup.apply(CATALOG_URL).orElse(DwdEndpoints.STATION_CATALOG.toString()), CATALOG_URL);
        tick = Duration.ofSeconds(seconds(lookup.apply(TICK_SECONDS), DEFAULT_TICK_SECONDS, 1, 3600, TICK_SECONDS));
        initialDelay = Duration.ofSeconds(seconds(lookup.apply(INITIAL_DELAY_SECONDS), DEFAULT_INITIAL_DELAY_SECONDS,
                0, 3600, INITIAL_DELAY_SECONDS));
    }

    /** URL of the MOSMIX_L file of a station. */
    public URI mosmixUri(String stationId) {
        String id = DwdEndpoints.normalizeStationId(stationId);
        return URI.create(mosmixBase + id + "/kml/MOSMIX_L_LATEST_" + id + ".kmz");
    }

    public URI catalogUri() {
        return catalogUri;
    }

    public Duration tick() {
        return tick;
    }

    public Duration initialDelay() {
        return initialDelay;
    }

    private static Optional<String> lookup(String property) {
        try {
            return ConfigProvider.getConfig().getOptionalValue(property, String.class)
                    .map(String::strip).filter(value -> !value.isEmpty());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    static String mosmixBase(String value) {
        String base = value.endsWith("/") ? value : value + "/";
        httpUri(base, MOSMIX_BASE_URL);
        return base;
    }

    static URI httpUri(String value, String property) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid URL in " + property + ": " + e.getMessage(), e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IllegalStateException(property + " must be an absolute http(s) URL without user info");
        }
        return uri;
    }

    private static long seconds(Optional<String> value, int fallback, int min, int max, String property) {
        if (value.isEmpty()) {
            return fallback;
        }
        try {
            long parsed = Long.parseLong(value.get());
            if (parsed < min || parsed > max) {
                throw new IllegalStateException(property + " must be between " + min + " and " + max);
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalStateException(property + " must be a number of seconds", e);
        }
    }
}
