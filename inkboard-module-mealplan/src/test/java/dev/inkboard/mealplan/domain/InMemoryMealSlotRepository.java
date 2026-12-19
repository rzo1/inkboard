package dev.inkboard.mealplan.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Test fake. */
public class InMemoryMealSlotRepository implements MealSlotRepository {

    private final Map<String, MealSlot> store = new LinkedHashMap<>();

    @Override
    public synchronized List<MealSlot> findAll() {
        return new ArrayList<>(store.values());
    }

    @Override
    public synchronized Optional<MealSlot> find(String id) {
        return Optional.ofNullable(store.get(id));
    }

    @Override
    public synchronized void save(MealSlot slot) {
        store.put(slot.id(), slot);
    }

    @Override
    public synchronized boolean delete(String id) {
        return store.remove(id) != null;
    }

    public static InMemoryMealSlotRepository withDefaults() {
        InMemoryMealSlotRepository repo = new InMemoryMealSlotRepository();
        MealSlot.defaults().forEach(repo::save);
        return repo;
    }
}
