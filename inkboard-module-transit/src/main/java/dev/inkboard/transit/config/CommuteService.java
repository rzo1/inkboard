package dev.inkboard.transit.config;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.transit.TransitModule;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.model.ProductClass;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The commutes: the row itself is a JPA entity (unit {@value TransitModule#PERSISTENCE_UNIT}), persons and windows
 * are child rows written with the JDBC helper in the same JTA transaction. Every method runs in a container
 * transaction, and none of them talks to a provider (no transaction spans an HTTP call).
 *
 * <p>Referential integrity is the database's (PostgreSQL, M6c): the foreign keys to {@code transit_provider}
 * ({@code ON DELETE RESTRICT}) and {@code core_person} ({@code ON DELETE CASCADE}) take {@code FOR KEY SHARE} on the
 * parent row, so a commute saved while its provider or one of its persons is deleted either waits for the deletion
 * and then fails with SQL state 23503, or makes the deletion wait. The 23503 of a write here is answered with
 * 400 {@code validation_failed} ({@code providerId: no such provider}) or 400 {@code unknown_person}; the transaction
 * is rolled back (PostgreSQL cannot continue it after a failed statement anyway). No application-level locks.
 */
@ApplicationScoped
@Transactional
public class CommuteService {

    public static final int MAX_COMMUTES = 30;

    @PersistenceContext(unitName = TransitModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private Jdbc jdbc;

    @Inject
    private PersonDirectory persons;

    @Inject
    private Clock clock;

    private record WindowRow(long commuteId, DisplayWindow window) {
    }

    private record PersonRow(long commuteId, long personId) {
    }

    /** All commutes by name. */
    public List<CommuteRecord> commutes() {
        List<CommuteEntity> entities = em.createQuery("SELECT c FROM CommuteEntity c ORDER BY c.name, c.id",
                CommuteEntity.class).getResultList();
        if (entities.isEmpty()) {
            return List.of();
        }
        Map<Long, List<PersonRef>> people = new HashMap<>();
        for (PersonRow row : jdbc.query("SELECT commute_id, person_id FROM transit_commute_person"
                + " ORDER BY commute_id, person_id", rs -> new PersonRow(rs.getLong(1), rs.getLong(2)))) {
            people.computeIfAbsent(row.commuteId(), id -> new ArrayList<>()).add(PersonRef.of(row.personId()));
        }
        Map<Long, List<DisplayWindow>> windows = new HashMap<>();
        for (WindowRow row : jdbc.query("SELECT commute_id, days, start_minute, end_minute FROM transit_commute_window"
                + " ORDER BY commute_id, position", rs -> new WindowRow(rs.getLong(1),
                        DisplayWindow.ofMinutes(days(rs.getString(2)), rs.getInt(3), rs.getInt(4))))) {
            windows.computeIfAbsent(row.commuteId(), id -> new ArrayList<>()).add(row.window());
        }
        return entities.stream().map(entity -> toRecord(entity, people.getOrDefault(entity.getId(), List.of()),
                windows.getOrDefault(entity.getId(), List.of()))).toList();
    }

    public Optional<CommuteRecord> find(long id) {
        CommuteEntity entity = id > 0 ? em.find(CommuteEntity.class, id) : null;
        return entity == null ? Optional.empty() : Optional.of(load(entity));
    }

    /** @throws ApiError 404 */
    public CommuteRecord commute(long id) {
        return find(id).orElseThrow(() -> ApiError.notFound("Commute"));
    }

    /** A commute was changed since the client loaded its version; {@link #current()} is the stored one. */
    public static final class ConflictException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient CommuteRecord current;

        ConflictException(CommuteRecord current) {
            super("The commute was changed in the meantime", null, false, false);
            this.current = current;
        }

        public CommuteRecord current() {
            return current;
        }
    }

    public CommuteRecord create(CommuteRecord input) {
        // count under the module's lock row: two concurrent creates cannot both pass the limit
        lock("commutes");
        long count = em.createQuery("SELECT COUNT(c) FROM CommuteEntity c", Long.class).getSingleResult();
        if (count >= MAX_COMMUTES) {
            throw ApiError.conflict("limit_reached", "At most " + MAX_COMMUTES + " commutes are supported");
        }
        check(input);
        CommuteEntity entity = new CommuteEntity(clock.millis());
        apply(entity, input);
        em.persist(entity);
        flush();
        writeChildren(entity.getId(), input);
        return load(entity);
    }

    /**
     * Updates the commute if it is still at {@code expectedVersion} (the version the edit form was loaded with). The
     * row is locked first, so the version check and the write see the same state.
     *
     * @throws ConflictException if it was changed since (409 with the current commute)
     * @throws ApiError 404 if it does not exist
     */
    public CommuteRecord update(long id, int expectedVersion, CommuteRecord input) {
        if (id <= 0 || jdbc.query("SELECT id FROM transit_commute WHERE id = ? FOR UPDATE", rs -> rs.getLong(1), id)
                .isEmpty()) {
            throw ApiError.notFound("Commute");
        }
        CommuteEntity entity = entity(id);
        em.refresh(entity); // the locked, committed state (the context may have loaded it before the lock)
        if (entity.getVersion() != expectedVersion) {
            throw new ConflictException(load(entity));
        }
        check(input);
        apply(entity, input);
        entity.setUpdatedMs(clock.millis());
        flush();
        writeChildren(id, input);
        return load(entity);
    }

    public void delete(long id) {
        em.remove(entity(id));
        em.flush();
    }

    /** Number of commutes a person travels on (deletion dialog). */
    public int usage(long personId) {
        return jdbc.queryOne("SELECT COUNT(*) FROM transit_commute_person WHERE person_id = ?",
                rs -> rs.getInt(1), personId).orElse(0);
    }

    /**
     * A person is deleted (inside the core's transaction). {@code MOVE_TO_SHARED}: the person is removed from
     * every commute, a commute nobody else travels on becomes shared. {@code DELETE_ITEMS}: commutes only this
     * person travels on are deleted, from shared ones with others the person is removed.
     *
     * @return number of commutes deleted
     */
    @Transactional(Transactional.TxType.MANDATORY)
    public int releasePerson(long personId, PersonDeletionPolicy policy) {
        int deleted = 0;
        if (policy == PersonDeletionPolicy.DELETE_ITEMS) {
            em.flush();
            // lock the person's commutes in id order (one order in every transaction: no deadlock between two
            // person deletions, or a deletion and a commute update), then decide on the latest committed state
            jdbc.query("SELECT c.id FROM transit_commute c WHERE c.id IN (SELECT commute_id FROM transit_commute_person"
                    + " WHERE person_id = ?) ORDER BY c.id FOR UPDATE", rs -> rs.getLong(1), personId);
            List<Long> alone = jdbc.query("SELECT p.commute_id FROM transit_commute_person p WHERE p.person_id = ?"
                    + " AND NOT EXISTS (SELECT 1 FROM transit_commute_person o WHERE o.commute_id = p.commute_id"
                    + " AND o.person_id <> p.person_id) ORDER BY p.commute_id", rs -> rs.getLong(1), personId);
            for (long id : alone) {
                CommuteEntity entity = em.find(CommuteEntity.class, id);
                if (entity != null) {
                    em.remove(entity);
                    deleted++;
                }
            }
            em.flush();
        }
        jdbc.update("DELETE FROM transit_commute_person WHERE person_id = ?", personId);
        return deleted;
    }

    /** Row lock on a module lock row ({@code transit_lock}) until the end of the transaction. */
    void lock(String name) {
        jdbc.query("SELECT lock_name FROM transit_lock WHERE lock_name = ? FOR UPDATE", rs -> rs.getString(1), name);
    }

    private void check(CommuteRecord input) {
        List<String> problems = new ArrayList<>();
        if (em.find(ProviderEntity.class, input.providerId()) == null) {
            problems.add("providerId: no such provider");
        }
        for (PersonRef person : input.persons()) {
            if (!persons.exists(person)) {
                problems.add("personIds: no person with id " + person.id());
            }
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
    }

    private void apply(CommuteEntity entity, CommuteRecord input) {
        entity.setName(input.name());
        entity.setProviderId(input.providerId());
        entity.setStopId(input.stopId());
        entity.setStopName(input.stopName());
        entity.setDestinations(String.join("\n", input.destinations()));
        entity.setVia(String.join("\n", input.via()));
        entity.setLines(String.join("\n", input.lines()));
        entity.setProducts(String.join("\n", input.products().stream().sorted().map(CommuteRecord::wireName)
                .toList()));
        entity.setPlatforms(String.join("\n", input.platforms()));
        entity.setWalkingMinutes(input.walkingMinutes());
        entity.setMaxRows(input.maxRows());
        entity.setLeadMinutes(input.leadMinutes());
        entity.setRefreshMinutes(input.refreshMinutes());
        entity.setEnabled(input.enabled());
    }

    /**
     * Writes the commute row now. A 23503 here can only come from {@code provider_id}: the provider was deleted after
     * {@link #check} saw it (the key check waited for that deletion). A commute deleted while it was updated (the
     * update found no row) is gone: 404.
     */
    private void flush() {
        try {
            em.flush();
        } catch (OptimisticLockException e) {
            throw ApiError.notFound("Commute");
        } catch (PersistenceException e) {
            if (SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION)) {
                throw ApiError.invalid("providerId: no such provider");
            }
            throw e;
        }
    }

    private void writeChildren(long id, CommuteRecord input) {
        jdbc.update("DELETE FROM transit_commute_person WHERE commute_id = ?", id);
        for (PersonRef person : input.persons()) {
            try {
                jdbc.update("INSERT INTO transit_commute_person (commute_id, person_id) VALUES (?, ?)", id,
                        person.id());
            } catch (RuntimeException e) {
                // the commute row is written (and locked) by this transaction, so a 23503 is the person: deleted
                // after check() saw it (the key check waited for that deletion)
                if (SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION)) {
                    throw ApiError.unknownPerson("personIds");
                }
                throw e;
            }
        }
        jdbc.update("DELETE FROM transit_commute_window WHERE commute_id = ?", id);
        int position = 0;
        for (DisplayWindow window : input.windows()) {
            jdbc.update("INSERT INTO transit_commute_window (commute_id, position, days, start_minute, end_minute)"
                    + " VALUES (?, ?, ?, ?, ?)", id, position++, String.join(",", CommuteInput.dayCodes(window.days())),
                    window.startMinute(), window.endMinute());
        }
    }

    private CommuteEntity entity(long id) {
        CommuteEntity entity = id > 0 ? em.find(CommuteEntity.class, id) : null;
        if (entity == null) {
            throw ApiError.notFound("Commute");
        }
        return entity;
    }

    private CommuteRecord load(CommuteEntity entity) {
        List<PersonRef> people = jdbc.query("SELECT person_id FROM transit_commute_person WHERE commute_id = ?"
                + " ORDER BY person_id", rs -> PersonRef.of(rs.getLong(1)), entity.getId());
        List<DisplayWindow> windows = jdbc.query("SELECT days, start_minute, end_minute FROM transit_commute_window"
                + " WHERE commute_id = ? ORDER BY position", rs -> DisplayWindow.ofMinutes(days(rs.getString(1)),
                        rs.getInt(2), rs.getInt(3)), entity.getId());
        return toRecord(entity, people, windows);
    }

    private static CommuteRecord toRecord(CommuteEntity entity, List<PersonRef> people, List<DisplayWindow> windows) {
        Set<ProductClass> products = EnumSet.noneOf(ProductClass.class);
        for (String value : lines(entity.getProducts())) {
            CommuteRecord.parseProduct(value).ifPresent(products::add);
        }
        return new CommuteRecord(entity.getId(), entity.getName(), people, entity.getProviderId(), entity.getStopId(),
                entity.getStopName(), lines(entity.getDestinations()), lines(entity.getVia()), lines(entity.getLines()),
                products, lines(entity.getPlatforms()), entity.getWalkingMinutes(), entity.getMaxRows(),
                entity.getLeadMinutes(), entity.getRefreshMinutes(), entity.isEnabled(), windows,
                entity.getVersion());
    }

    private static List<String> lines(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.split("\n")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static Set<DayOfWeek> days(String text) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (String code : text.split(",")) {
            for (DayOfWeek day : DayOfWeek.values()) {
                if (day.name().startsWith(code.strip()) && code.strip().length() == 3) {
                    days.add(day);
                }
            }
        }
        return days;
    }
}
