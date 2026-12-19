package dev.inkboard.weather.service;

import dev.inkboard.weather.warnings.LocationKey;
import dev.inkboard.weather.warnings.WfsQuery;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import java.net.URI;
import java.util.Optional;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Operational setting of the DWD warnings from MicroProfile Config: {@value #WFS_URL}
 * ({@code INKBOARD_WEATHER_WARNINGS_WFS_URL}), the OWS endpoint of DWD's GeoServer, default
 * {@link WfsQuery#DEFAULT_BASE}. It only changes for tests (a local stub) or if DWD moves the service. The refresh
 * interval is functional configuration and lives in the database ({@link WarningsSettings}).
 */
@ApplicationScoped
public class WarningsConfig {

    public static final String WFS_URL = "inkboard.weather.warnings.wfs-url";

    private String base;

    @PostConstruct
    void init() {
        String value = lookup().orElse(WfsQuery.DEFAULT_BASE);
        WeatherConfig.httpUri(value, WFS_URL);
        base = value;
    }

    /** The WFS request for the warnings at a location. */
    public URI uri(LocationKey location) {
        return WfsQuery.uri(base, location);
    }

    public String base() {
        return base;
    }

    private static Optional<String> lookup() {
        try {
            return ConfigProvider.getConfig().getOptionalValue(WFS_URL, String.class)
                    .map(String::strip).filter(value -> !value.isEmpty());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
