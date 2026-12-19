-- M9 final review: the override of a deleted target goes with the target (ON DELETE CASCADE), as every other
-- per-target row of the installation (core pages, battery samples). V1 relied on the weather scheduler pruning
-- orphans, which left them behind while the scheduler was off and let a save race a target deletion. Modules may
-- reference core tables (core_person is referenced by calendar, todo, transit and messages, see core V3).
-- Orphans of the old scheme are removed first, so the constraint can be added.
DELETE FROM weather_station_override WHERE target_id NOT IN (SELECT id FROM core_target);

ALTER TABLE weather_station_override
    ADD CONSTRAINT fk_weather_station_override_target FOREIGN KEY (target_id) REFERENCES core_target (id)
        ON DELETE CASCADE;
