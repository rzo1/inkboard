package dev.inkboard.core.testsupport;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.settings.SettingEntity;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.settings.SettingsStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.util.List;

/** Test EJB: work that spans JPA and the JDBC helper inside one container transaction. */
@ApplicationScoped
@Transactional
public class TxProbeBean {

    @PersistenceContext(unitName = CoreModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private Jdbc jdbc;

    @Inject
    private SettingsStore settings;

    /** Writes through the settings service (a nested EJB call in the same transaction), then fails. */
    public void storeThenFail(String key) {
        settings.put(key, "must not survive");
        throw new IllegalStateException("boom");
    }

    /**
     * Writes one row with JPA and one with the JDBC helper.
     *
     * @return the keys the JDBC helper sees before the transaction ends: it sees the JPA row only
     *         if both use the same connection, i.e. the same transaction
     */
    public List<String> jpaAndJdbc(String jpaKey, String jdbcKey, boolean fail) {
        SettingEntity entity = new SettingEntity(jpaKey);
        entity.setValue("jpa");
        em.persist(entity);
        em.flush();
        jdbc.update("INSERT INTO core_setting (setting_key, setting_value, updated_ms) VALUES (?, ?, ?)",
                jdbcKey, "jdbc", 1L);
        List<String> seen = jdbc.query(
                "SELECT setting_key FROM core_setting WHERE setting_key IN (?, ?) ORDER BY setting_key",
                row -> row.getString(1), jpaKey, jdbcKey);
        if (fail) {
            throw new IllegalStateException("boom");
        }
        return seen;
    }
}
