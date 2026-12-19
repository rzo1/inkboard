package dev.inkboard.core.settings;

import dev.inkboard.core.CoreModule;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.settings.SettingsStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The settings store: key/value pairs in {@code core_setting}, optionally encrypted with the
 * installation's secret key. Every method runs in a container transaction and joins the caller's
 * transaction if there is one.
 */
@ApplicationScoped
@Transactional
public class SettingsService implements SettingsStore {

    @PersistenceContext(unitName = CoreModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private SecretCipher cipher;

    @Inject
    private Clock clock;

    @Override
    public Optional<String> get(String key) {
        SettingEntity entity = em.find(SettingEntity.class, requireKey(key));
        return entity == null ? Optional.empty() : Optional.ofNullable(entity.getValue());
    }

    @Override
    public void put(String key, String value) {
        requireKey(key);
        if (value == null) {
            remove(key);
            return;
        }
        SettingEntity entity = em.find(SettingEntity.class, key);
        if (entity == null) {
            entity = new SettingEntity(key);
            entity.setValue(value);
            entity.setUpdatedMs(clock.millis());
            em.persist(entity);
        } else {
            entity.setValue(value);
            entity.setUpdatedMs(clock.millis());
        }
    }

    @Override
    public void remove(String key) {
        SettingEntity entity = em.find(SettingEntity.class, requireKey(key));
        if (entity != null) {
            em.remove(entity);
        }
    }

    @Override
    public Map<String, String> withPrefix(String prefix) {
        String escaped = prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        Map<String, String> result = new LinkedHashMap<>();
        em.createQuery("SELECT s FROM SettingEntity s WHERE s.key LIKE :prefix ESCAPE '\\' ORDER BY s.key",
                        SettingEntity.class)
                .setParameter("prefix", escaped + "%")
                .getResultList()
                .forEach(setting -> result.put(setting.getKey(), setting.getValue()));
        return result;
    }

    @Override
    public void putSecret(String key, String plaintext) {
        put(key, plaintext == null ? null : cipher.encrypt(plaintext));
    }

    @Override
    public Optional<String> getSecret(String key) {
        return get(key).map(cipher::decrypt);
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Invalid settings key (1.." + MAX_KEY_LENGTH + " characters)");
        }
        return key;
    }
}
