package dev.inkboard.waste.config;

import dev.inkboard.spi.web.ApiError;
import dev.inkboard.waste.WasteModule;
import dev.inkboard.waste.type.WasteType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Manual pickups and per-type display settings (JPA, unit {@value WasteModule#PERSISTENCE_UNIT}). Every method runs
 * in a container transaction.
 */
@ApplicationScoped
@Transactional
public class WasteConfig {

    /** Upper bound of manual pickups (they are one-offs; old ones can be deleted). */
    public static final int MAX_ENTRIES = 2_000;
    public static final int MAX_NOTE = 100;
    public static final int MAX_LABEL = 40;

    @PersistenceContext(unitName = WasteModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private Clock clock;

    // ---- manual pickups -------------------------------------------------------------------

    /** Manual pickups in {@code [from, to]} by day. */
    public List<ManualEntry> entries(LocalDate from, LocalDate to) {
        return em.createQuery("SELECT e FROM ManualEntryEntity e WHERE e.pickupDate >= :from AND e.pickupDate <= :to "
                + "ORDER BY e.pickupDate, e.id", ManualEntryEntity.class).setParameter("from", from)
                .setParameter("to", to).setMaxResults(MAX_ENTRIES).getResultList().stream()
                .map(WasteConfig::toEntry).toList();
    }

    /** All manual pickups by day. */
    public List<ManualEntry> entries() {
        return em.createQuery("SELECT e FROM ManualEntryEntity e ORDER BY e.pickupDate, e.id", ManualEntryEntity.class)
                .setMaxResults(MAX_ENTRIES).getResultList().stream().map(WasteConfig::toEntry).toList();
    }

    /** Whether any manual pickup exists. */
    public boolean anyEntries() {
        return !em.createQuery("SELECT e.id FROM ManualEntryEntity e", Long.class).setMaxResults(1).getResultList()
                .isEmpty();
    }

    public ManualEntry createEntry(LocalDate date, WasteType type, String note) {
        long count = em.createQuery("SELECT COUNT(e) FROM ManualEntryEntity e", Long.class).getSingleResult();
        if (count >= MAX_ENTRIES) {
            throw ApiError.conflict("limit_reached", "At most " + MAX_ENTRIES + " manual pickups are supported");
        }
        ManualEntryEntity entity = new ManualEntryEntity(clock.millis());
        apply(entity, date, type, note);
        em.persist(entity);
        em.flush();
        return toEntry(entity);
    }

    public ManualEntry updateEntry(long id, LocalDate date, WasteType type, String note) {
        ManualEntryEntity entity = id > 0 ? em.find(ManualEntryEntity.class, id) : null;
        if (entity == null) {
            throw ApiError.notFound("Entry");
        }
        apply(entity, date, type, note);
        em.flush();
        return toEntry(entity);
    }

    /** Deletes an entry; one that is already gone is fine (idempotent). */
    public void deleteEntry(long id) {
        ManualEntryEntity entity = id > 0 ? em.find(ManualEntryEntity.class, id) : null;
        if (entity != null) {
            em.remove(entity);
            em.flush();
        }
    }

    private static void apply(ManualEntryEntity entity, LocalDate date, WasteType type, String note) {
        entity.setPickupDate(date);
        entity.setTypeId(type.id());
        entity.setNote(note == null || note.isBlank() ? null : note);
    }

    private static ManualEntry toEntry(ManualEntryEntity entity) {
        return new ManualEntry(entity.getId(), entity.getPickupDate(),
                WasteType.parse(entity.getTypeId()).orElse(WasteType.OTHER), entity.getNote());
    }

    // ---- type settings --------------------------------------------------------------------

    /** The settings of every type (defaults for a type without a row). */
    public Map<WasteType, TypeSetting> typeSettings() {
        Map<WasteType, TypeSetting> settings = new EnumMap<>(WasteType.class);
        for (WasteType type : WasteType.values()) {
            settings.put(type, TypeSetting.defaults(type));
        }
        for (TypeSettingEntity entity : em.createQuery("SELECT t FROM TypeSettingEntity t", TypeSettingEntity.class)
                .getResultList()) {
            WasteType.parse(entity.getTypeId()).ifPresent(type -> settings.put(type,
                    new TypeSetting(type, entity.isHidden(), entity.getLabel())));
        }
        return settings;
    }

    /** @param label replacement name, or {@code null} for the built-in one */
    public TypeSetting updateType(WasteType type, boolean hidden, String label) {
        TypeSettingEntity entity = em.find(TypeSettingEntity.class, type.id());
        if (entity == null) {
            entity = new TypeSettingEntity(type.id());
            em.persist(entity);
        }
        entity.setHidden(hidden);
        entity.setLabel(label == null || label.isBlank() ? null : label);
        em.flush();
        return new TypeSetting(type, entity.isHidden(), entity.getLabel());
    }
}
