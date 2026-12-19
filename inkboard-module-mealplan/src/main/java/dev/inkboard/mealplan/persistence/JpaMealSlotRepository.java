package dev.inkboard.mealplan.persistence;

import dev.inkboard.mealplan.MealPlanModule;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.domain.MealSlotExistsException;
import dev.inkboard.mealplan.domain.MealSlotInUseException;
import dev.inkboard.mealplan.domain.MealSlotRepository;
import dev.inkboard.spi.db.SqlStates;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Optional;

/**
 * Slots with OpenJPA (persistence unit {@value MealPlanModule#PERSISTENCE_UNIT}). Always runs inside
 * the caller's transaction ({@code MANDATORY}): the services own the transaction boundaries.
 */
@ApplicationScoped
@Transactional(Transactional.TxType.MANDATORY)
public class JpaMealSlotRepository implements MealSlotRepository {

    @PersistenceContext(unitName = MealPlanModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Override
    public List<MealSlot> findAll() {
        return em.createQuery("SELECT s FROM MealSlotEntity s ORDER BY s.sortOrder, s.id", MealSlotEntity.class)
                .getResultList().stream().map(MealSlotEntity::toSlot).toList();
    }

    @Override
    public Optional<MealSlot> find(String id) {
        if (!MealSlot.isValidId(id)) {
            return Optional.empty();
        }
        return Optional.ofNullable(em.find(MealSlotEntity.class, id)).map(MealSlotEntity::toSlot);
    }

    @Override
    public void save(MealSlot slot) {
        MealSlotEntity entity = em.find(MealSlotEntity.class, slot.id());
        if (entity == null) {
            entity = new MealSlotEntity(slot.id());
            entity.apply(slot);
            em.persist(entity);
            // now, not at commit: a concurrent create of the same id (both passed the service's check) waits for
            // the other insert here and then fails with 23505, answered as 409 slot_exists instead of a rollback
            // exception at commit (500)
            try {
                em.flush();
            } catch (PersistenceException e) {
                if (SqlStates.is(e, SqlStates.UNIQUE_VIOLATION)) {
                    throw new MealSlotExistsException(slot.id());
                }
                throw e;
            }
        } else {
            entity.apply(slot);
        }
    }

    @Override
    public boolean delete(String id) {
        MealSlotEntity entity = MealSlot.isValidId(id) ? em.find(MealSlotEntity.class, id) : null;
        if (entity == null) {
            return false;
        }
        em.remove(entity);
        // now, not at commit: an entry added meanwhile (committed after our count, or still uncommitted: the
        // DELETE then waits for it) makes the foreign key refuse the delete here, answered as "in use"
        try {
            em.flush();
        } catch (PersistenceException e) {
            if (SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION)) {
                throw new MealSlotInUseException(id);
            }
            throw e;
        }
        return true;
    }
}
