package dev.inkboard.mealplan.domain;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Slot configuration. Each public method runs in one transaction (CDI {@code @Transactional}, joins
 * the caller's transaction if there is one). Plain construction with repositories (tests) works
 * without a container.
 */
@ApplicationScoped
@Transactional
public class MealSlotService {

    /** Distance between sort orders written by {@link #reorder}. */
    public static final int SORT_STEP = 10;

    private final MealSlotRepository slots;
    private final MealEntryRepository entries;

    /** For the CDI proxy only. */
    protected MealSlotService() {
        this.slots = null;
        this.entries = null;
    }

    @Inject
    public MealSlotService(MealSlotRepository slots, MealEntryRepository entries) {
        this.slots = Objects.requireNonNull(slots, "slots");
        this.entries = Objects.requireNonNull(entries, "entries");
    }

    /** All slots in display order. */
    public List<MealSlot> all() {
        return slots.findAll().stream().sorted(MealSlot.ORDER).toList();
    }

    public List<MealSlot> active() {
        return all().stream().filter(MealSlot::active).toList();
    }

    /**
     * Seeds the default slots if no slot exists at all (first start). Does nothing once the user has
     * any slot, even if all are inactive.
     *
     * @return whether the defaults were written
     */
    public boolean ensureDefaults() {
        if (!slots.findAll().isEmpty()) {
            return false;
        }
        MealSlot.defaults().forEach(slots::save);
        return true;
    }

    /**
     * Creates a new slot at the end of the order.
     *
     * @param id   the wanted id, or {@code null} to derive one from the German name
     *             ({@link MealSlot#suggestId})
     * @throws MealSlotExistsException if a slot with the given id exists
     * @throws IllegalArgumentException if the id is invalid
     */
    public MealSlot create(String id, LocalizedName name, boolean active) {
        Objects.requireNonNull(name, "name");
        List<MealSlot> existing = slots.findAll();
        Set<String> taken = new HashSet<>();
        existing.forEach(s -> taken.add(s.id()));
        String slotId = id == null ? MealSlot.suggestId(name.de(), taken) : id;
        if (!MealSlot.isValidId(slotId)) {
            throw new IllegalArgumentException("invalid slot id '" + slotId + "', expected [a-z][a-z0-9_-]{0,31}");
        }
        if (taken.contains(slotId)) {
            throw new MealSlotExistsException(slotId);
        }
        int sortOrder = existing.stream().mapToInt(MealSlot::sortOrder).max().orElse(0) + SORT_STEP;
        MealSlot slot = new MealSlot(slotId, name, sortOrder, active);
        slots.save(slot);
        return slot;
    }

    /**
     * Changes name and/or active flag of a slot; {@code null} keeps the current value.
     *
     * @throws MealSlotNotFoundException if the slot does not exist
     */
    public MealSlot update(String id, LocalizedName name, Boolean active) {
        MealSlot slot = slots.find(id).orElseThrow(() -> new MealSlotNotFoundException(id));
        MealSlot updated = slot;
        if (name != null) {
            updated = updated.withName(name);
        }
        if (active != null) {
            updated = updated.withActive(active);
        }
        slots.save(updated);
        return updated;
    }

    /** Creates or updates a slot (name, sort order, active flag). */
    public MealSlot save(MealSlot slot) {
        slots.save(Objects.requireNonNull(slot, "slot"));
        return slot;
    }

    public MealSlot setActive(String id, boolean active) {
        MealSlot slot = slots.find(id).orElseThrow(() -> new MealSlotNotFoundException(id));
        MealSlot updated = slot.withActive(active);
        slots.save(updated);
        return updated;
    }

    /**
     * Sets the order of all slots.
     *
     * @param ids every slot id exactly once, in the new order
     */
    public List<MealSlot> reorder(List<String> ids) {
        Map<String, MealSlot> byId = slots.findAll().stream()
                .collect(Collectors.toMap(MealSlot::id, Function.identity()));
        Set<String> given = new HashSet<>(ids);
        if (given.size() != ids.size() || !given.equals(byId.keySet())) {
            throw new IllegalArgumentException("reorder needs every slot id exactly once: " + byId.keySet());
        }
        for (int i = 0; i < ids.size(); i++) {
            slots.save(byId.get(ids.get(i)).withSortOrder((i + 1) * SORT_STEP));
        }
        return all();
    }

    /**
     * Deletes a slot that has no entries.
     *
     * @throws MealSlotInUseException if entries reference the slot
     */
    public boolean delete(String id) {
        // a first entry saved concurrently is either committed before (counted below) or refused by the
        // foreign key when the slot row is deleted (MealSlotRepository.delete: MealSlotInUseException)
        if (slots.find(id).isEmpty()) {
            return false;
        }
        long used = entries.countBySlot(id);
        if (used > 0) {
            throw new MealSlotInUseException(id, used);
        }
        return slots.delete(id);
    }
}
