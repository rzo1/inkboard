package dev.inkboard.core.person;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDeletionHook;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.person.PersonUsage;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The persons of the household (JPA, {@code core_person}) and the {@link PersonDirectory} of the
 * modules. Every method runs in a container transaction.
 *
 * <p><b>Deleting a person</b> calls every module's {@link PersonDeletionHook} in the same transaction
 * before the row is removed, so the modules' items become shared or are removed together with the
 * person, or nothing changes at all.
 */
@ApplicationScoped
@Transactional
public class PersonService implements PersonDirectory {

    /** Upper bound of persons per installation. */
    public static final int MAX_PERSONS = 30;

    private static final Logger LOG = LogManager.getLogger(PersonService.class);

    @PersistenceContext(unitName = CoreModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private Instance<PersonDeletionHook> hooks;

    @Inject
    private Clock clock;

    @Override
    public List<Person> persons() {
        return entities().stream().map(PersonEntity::toPerson).toList();
    }

    @Override
    public Optional<Person> find(long id) {
        PersonEntity entity = id > 0 ? em.find(PersonEntity.class, id) : null;
        return entity == null ? Optional.empty() : Optional.of(entity.toPerson());
    }

    /** @throws ApiException 404 if there is no such person */
    public Person person(long id) {
        return find(id).orElseThrow(() -> ApiException.notFound("Person"));
    }

    public Person create(PersonData data) {
        lockPersons();
        List<PersonEntity> all = entities();
        if (all.size() >= MAX_PERSONS) {
            throw new ApiException(409, "limit_reached", "At most " + MAX_PERSONS + " persons are supported");
        }
        PersonMarker marker = data.marker();
        if (marker == null) {
            marker = PersonMarker.suggest(all.stream().map(e -> e.toPerson().marker()).toList())
                    .orElseThrow(() -> ApiException.invalid("marker: every marker is taken; choose one explicitly"));
        }
        requireDistinct(marker, all, null);
        int sortOrder = data.sortOrder() != null ? data.sortOrder()
                : all.stream().mapToInt(PersonEntity::getSortOrder).max().orElse(-1) + 1;
        PersonEntity entity = new PersonEntity(clock.millis());
        apply(entity, data, marker, sortOrder);
        em.persist(entity);
        em.flush();
        return entity.toPerson();
    }

    public Person update(long id, PersonData data) {
        lockPersons();
        PersonEntity entity = entity(id);
        PersonMarker marker = data.marker() == null ? entity.toPerson().marker() : data.marker();
        requireDistinct(marker, entities(), entity.getId());
        apply(entity, data, marker, data.sortOrder() == null ? entity.getSortOrder() : data.sortOrder());
        entity.setUpdatedMs(clock.millis());
        return entity.toPerson();
    }

    /** Sets the sort order to the position in {@code ids}, which must name every person exactly once. */
    public List<Person> reorder(List<Long> ids) {
        lockPersons();
        List<PersonEntity> all = entities();
        Set<Long> existing = new HashSet<>();
        all.forEach(entity -> existing.add(entity.getId()));
        if (ids.size() != all.size() || !existing.equals(new HashSet<>(ids))) {
            throw ApiException.invalid("personIds: must list every person exactly once");
        }
        long now = clock.millis();
        for (PersonEntity entity : all) {
            entity.setSortOrder(ids.indexOf(entity.getId()));
            entity.setUpdatedMs(now);
        }
        return persons();
    }

    /** What the modules hold of a person, for the confirmation dialog. */
    public List<PersonUsage> usage(long id) {
        entity(id);
        List<PersonUsage> usage = new ArrayList<>();
        for (PersonDeletionHook hook : sortedHooks()) {
            usage.addAll(hook.usage(id));
        }
        return usage;
    }

    /**
     * Deletes a person: every module hook first (their items become shared or are deleted), then the
     * row, all in this transaction. A failing hook rolls everything back.
     */
    public void delete(long id, PersonDeletionPolicy policy) {
        lockPersons();
        PersonEntity entity = entity(id);
        for (PersonDeletionHook hook : sortedHooks()) {
            hook.onPersonDeleted(id, policy);
        }
        em.remove(entity);
        em.flush();
        LOG.info("Person {} deleted (items: {})", id, policy.wireName());
    }

    private List<PersonDeletionHook> sortedHooks() {
        List<PersonDeletionHook> list = new ArrayList<>();
        hooks.forEach(list::add);
        list.sort(Comparator.comparing(PersonDeletionHook::moduleId));
        return list;
    }

    /**
     * Serializes all person writes until this transaction ends: the limit, the "marker still free" check
     * and the suggestion read all rows and would otherwise race (two phones, a double tap). The unique
     * constraint on the marker is the safety net below this lock.
     */
    private void lockPersons() {
        em.createNativeQuery("SELECT lock_name FROM core_lock WHERE lock_name = 'persons' FOR UPDATE")
                .getResultList();
    }

    private PersonEntity entity(long id) {
        PersonEntity entity = id > 0 ? em.find(PersonEntity.class, id) : null;
        if (entity == null) {
            throw ApiException.notFound("Person");
        }
        return entity;
    }

    private List<PersonEntity> entities() {
        return em.createQuery("SELECT p FROM PersonEntity p ORDER BY p.sortOrder, p.name, p.id", PersonEntity.class)
                .getResultList();
    }

    /** Markers must be distinguishable in 16 grays from every other person's marker. */
    private static void requireDistinct(PersonMarker marker, List<PersonEntity> all, Long self) {
        for (PersonEntity other : all) {
            if (other.getId().equals(self)) {
                continue;
            }
            if (!marker.distinctFrom(other.toPerson().marker())) {
                throw new ApiException(400, "validation_failed", "The person is not valid",
                        List.of("marker: already used by " + other.getName()));
            }
        }
    }

    private static void apply(PersonEntity entity, PersonData data, PersonMarker marker, int sortOrder) {
        entity.setName(data.name());
        entity.setShortLabel(data.shortLabel());
        entity.setMarkerTone(marker.tone());
        entity.setMarkerStyle(marker.style().wireName());
        entity.setSortOrder(sortOrder);
        entity.setActive(data.active());
    }
}
