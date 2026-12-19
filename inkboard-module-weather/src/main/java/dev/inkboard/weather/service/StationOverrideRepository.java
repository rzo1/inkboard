package dev.inkboard.weather.service;

import dev.inkboard.weather.WeatherModule;
import dev.inkboard.weather.station.Station;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.util.LinkedHashMap;
import java.util.Map;

/** Database access to {@code weather_station_override} (JPA, container transactions). */
@ApplicationScoped
@Transactional
public class StationOverrideRepository {

    @PersistenceContext(unitName = WeatherModule.PERSISTENCE_UNIT)
    private EntityManager em;

    /** All overrides, target id to station. */
    public Map<String, Station> all() {
        Map<String, Station> result = new LinkedHashMap<>();
        em.createQuery("SELECT o FROM StationOverrideEntity o ORDER BY o.targetId", StationOverrideEntity.class)
                .getResultList()
                .forEach(entity -> result.put(entity.getTargetId(), entity.toStation()));
        return result;
    }

    /**
     * Stores the override. The row references {@code core_target} ({@code ON DELETE CASCADE}): a target deleted
     * before (or while, the key check waits for it) the override is saved makes this fail with 404.
     */
    public void put(String targetId, Station station, long nowMs) {
        StationOverrideEntity entity = em.find(StationOverrideEntity.class, targetId);
        if (entity == null) {
            entity = new StationOverrideEntity(targetId);
            entity.setStation(station);
            entity.setUpdatedMs(nowMs);
            em.persist(entity);
        } else {
            entity.setStation(station);
            entity.setUpdatedMs(nowMs);
        }
        try {
            em.flush();
        } catch (jakarta.persistence.PersistenceException e) {
            if (dev.inkboard.spi.db.SqlStates.is(e, dev.inkboard.spi.db.SqlStates.FOREIGN_KEY_VIOLATION)) {
                throw dev.inkboard.spi.web.ApiError.notFound("Target");
            }
            throw e;
        }
    }

    /** @return whether there was an override */
    public boolean remove(String targetId) {
        StationOverrideEntity entity = em.find(StationOverrideEntity.class, targetId);
        if (entity == null) {
            return false;
        }
        em.remove(entity);
        return true;
    }
}
