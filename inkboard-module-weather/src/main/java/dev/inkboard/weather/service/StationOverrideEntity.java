package dev.inkboard.weather.service;

import dev.inkboard.weather.station.Station;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The weather station chosen by hand for one target ({@code weather_station_override}). */
@Entity
@Table(name = "weather_station_override")
public class StationOverrideEntity {

    @Id
    @Column(name = "target_id", length = 64)
    private String targetId;

    @Column(name = "station_id", length = 5, nullable = false)
    private String stationId;

    @Column(name = "station_name", length = 100, nullable = false)
    private String stationName;

    @Column(name = "latitude", nullable = false)
    private double latitude;

    @Column(name = "longitude", nullable = false)
    private double longitude;

    @Column(name = "elevation_m", nullable = false)
    private int elevationMeters;

    /** Epoch milliseconds of the last change. */
    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected StationOverrideEntity() {
    }

    public StationOverrideEntity(String targetId) {
        this.targetId = targetId;
    }

    public String getTargetId() {
        return targetId;
    }

    public void setStation(Station station) {
        this.stationId = station.id();
        this.stationName = station.name().length() > 100 ? station.name().substring(0, 100) : station.name();
        this.latitude = station.latitude();
        this.longitude = station.longitude();
        this.elevationMeters = station.elevationMeters();
    }

    public Station toStation() {
        return new Station(stationId, stationName, latitude, longitude, elevationMeters);
    }

    public long getUpdatedMs() {
        return updatedMs;
    }

    public void setUpdatedMs(long updatedMs) {
        this.updatedMs = updatedMs;
    }
}
