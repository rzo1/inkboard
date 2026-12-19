package dev.inkboard.weather.dwd;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/** Locations of the DWD Open Data files used by the weather module. */
public final class DwdEndpoints {

    /**
     * Official MOSMIX station catalog ("mosmix_stationskatalog.cfg"), a fixed-width ISO-8859-1 text file.
     * It is published on www.dwd.de, not on opendata.dwd.de (checked 2026-12-06: opendata has no station
     * list for MOSMIX). The server sends no usable validators, so it is fetched
     * unconditionally and rarely.
     */
    public static final URI STATION_CATALOG = URI.create(
            "https://www.dwd.de/DE/leistungen/met_verfahren_mosmix/mosmix_stationskatalog.cfg"
                    + "?view=nasPublication&nn=16102");

    /** Base of the per-station MOSMIX_L files. */
    public static final String MOSMIX_L_SINGLE_STATIONS =
            "https://opendata.dwd.de/weather/local_forecasts/mos/MOSMIX_L/single_stations/";

    /** MOSMIX station ids: 4 or 5 characters, letters and digits (e.g. "10389", "Q246", "P0248"). */
    private static final Pattern STATION_ID = Pattern.compile("[A-Z0-9]{4,5}");

    private DwdEndpoints() {
    }

    /** {@code https://opendata.dwd.de/.../single_stations/{ID}/kml/MOSMIX_L_LATEST_{ID}.kmz}. */
    public static URI mosmixLatest(String stationId) {
        String id = normalizeStationId(stationId);
        return URI.create(MOSMIX_L_SINGLE_STATIONS + id + "/kml/MOSMIX_L_LATEST_" + id + ".kmz");
    }

    /**
     * Trims and upper-cases a station id and checks its syntax (it becomes part of a URL and a file name).
     *
     * @throws IllegalArgumentException if the id is not 4-5 letters/digits
     */
    public static String normalizeStationId(String stationId) {
        if (stationId == null) {
            throw new IllegalArgumentException("station id is null");
        }
        String id = stationId.strip().toUpperCase(Locale.ROOT);
        if (!STATION_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid MOSMIX station id: '" + stationId + "'");
        }
        return id;
    }

    /** Whether {@code stationId} is a syntactically valid MOSMIX station id (after trimming/upper-casing). */
    public static boolean isValidStationId(String stationId) {
        return stationId != null && STATION_ID.matcher(stationId.strip().toUpperCase(Locale.ROOT)).matches();
    }
}
