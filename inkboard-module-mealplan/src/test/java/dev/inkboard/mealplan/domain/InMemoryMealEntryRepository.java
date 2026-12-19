package dev.inkboard.mealplan.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Test fake; counts writes so tests can prove that nothing was written. */
public class InMemoryMealEntryRepository implements MealEntryRepository {

    private final Map<MealKey, MealEntry> store = new ConcurrentHashMap<>();
    public final AtomicInteger writes = new AtomicInteger();

    @Override
    public List<MealEntry> findBetween(LocalDate from, LocalDate toInclusive) {
        List<MealEntry> result = new ArrayList<>();
        for (MealEntry e : store.values()) {
            if (!e.date().isBefore(from) && !e.date().isAfter(toInclusive)) {
                result.add(e);
            }
        }
        return result;
    }

    @Override
    public Optional<MealEntry> find(LocalDate date, String slotId) {
        return Optional.ofNullable(store.get(new MealKey(date, slotId)));
    }

    @Override
    public void save(MealEntry entry) {
        writes.incrementAndGet();
        store.put(entry.key(), entry);
    }

    @Override
    public boolean insertIfAbsent(MealEntry entry) {
        boolean inserted = store.putIfAbsent(entry.key(), entry) == null;
        if (inserted) {
            writes.incrementAndGet();
        }
        return inserted;
    }

    @Override
    public boolean delete(LocalDate date, String slotId) {
        writes.incrementAndGet();
        return store.remove(new MealKey(date, slotId)) != null;
    }

    @Override
    public long countBySlot(String slotId) {
        return store.values().stream().filter(e -> e.slotId().equals(slotId)).count();
    }

    @Override
    public List<MealUsage> usageHistory() {
        return store.values().stream().map(e -> new MealUsage(e.text(), e.date())).toList();
    }

    public List<MealEntry> all() {
        return store.values().stream().sorted(MealEntry.BY_DATE_AND_SLOT_ID).toList();
    }

    public InMemoryMealEntryRepository with(List<MealEntry> entries) {
        entries.forEach(e -> store.put(e.key(), e));
        return this;
    }
}
