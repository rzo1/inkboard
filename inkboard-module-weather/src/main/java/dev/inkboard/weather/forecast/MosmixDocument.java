package dev.inkboard.weather.forecast;

import dev.inkboard.weather.station.Station;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Content of one single-station MOSMIX KML file.
 *
 * @param stationId       placemark {@code kml:name}
 * @param stationName     placemark {@code kml:description}, may be {@code null}
 * @param longitude       from {@code kml:coordinates} (decimal degrees), may be {@code null}
 * @param latitude        from {@code kml:coordinates} (decimal degrees), may be {@code null}
 * @param elevationMeters from {@code kml:coordinates}, may be {@code null}
 * @param issueTime       {@code dwd:IssueTime}
 * @param steps           one step per {@code dwd:TimeStep}, values converted to display units
 * @param elementsPresent the wanted elements that occurred in the file (others are missing = {@code null})
 * @param lengthMismatches number of wanted elements whose value list length differed from the number of time
 *                        steps (padded with {@code null} or cut)
 */
public record MosmixDocument(
        String stationId,
        String stationName,
        Double latitude,
        Double longitude,
        Double elevationMeters,
        Instant issueTime,
        List<ForecastStep> steps,
        Set<String> elementsPresent,
        int lengthMismatches) {

    public MosmixDocument {
        Objects.requireNonNull(stationId, "stationId");
        Objects.requireNonNull(issueTime, "issueTime");
        steps = List.copyOf(steps);
        elementsPresent = Set.copyOf(elementsPresent);
    }

    /** The station as described by the placemark, if it has valid coordinates. */
    public Optional<Station> station() {
        if (latitude == null || longitude == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(new Station(stationId, stationName == null ? stationId : stationName, latitude,
                    longitude, elevationMeters == null ? 0 : (int) Math.round(elevationMeters)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
