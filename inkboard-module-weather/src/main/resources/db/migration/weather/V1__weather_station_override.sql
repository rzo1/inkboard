-- M3: manual weather station per target (otherwise the station nearest to the target's location is used).
-- The station is stored completely (not only its id), so an override keeps working while the station
-- catalog is not available. No foreign key to core_target: modules do not reference the core's tables;
-- rows of deleted targets are removed by the weather scheduler.
-- Standard SQL only. Points in time are epoch milliseconds (BIGINT, UTC), as in the core.

CREATE TABLE weather_station_override (
    target_id    VARCHAR(64)      NOT NULL,
    station_id   VARCHAR(5)       NOT NULL,
    station_name VARCHAR(100)     NOT NULL,
    latitude     DOUBLE PRECISION NOT NULL,
    longitude    DOUBLE PRECISION NOT NULL,
    elevation_m  INTEGER          NOT NULL,
    updated_ms   BIGINT           NOT NULL,
    CONSTRAINT pk_weather_station_override PRIMARY KEY (target_id)
);
