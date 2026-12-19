package dev.inkboard.weather.station;

import dev.inkboard.weather.dwd.DwdEndpoints;
import java.util.Objects;

/**
 * A MOSMIX forecast station.
 *
 * @param id              DWD station id, upper case, 4-5 letters/digits (e.g. "10389", "Q246")
 * @param name            station name as DWD writes it (mostly upper case, e.g. "BERLIN-ALEX.")
 * @param latitude        decimal degrees, north positive
 * @param longitude       decimal degrees, east positive
 * @param elevationMeters station height above sea level in metres
 */
public record Station(String id, String name, double latitude, double longitude, int elevationMeters) {

    public Station {
        id = DwdEndpoints.normalizeStationId(id);
        name = Objects.requireNonNull(name, "name").strip();
        GeoMath.checkCoordinates(latitude, longitude);
    }
}
