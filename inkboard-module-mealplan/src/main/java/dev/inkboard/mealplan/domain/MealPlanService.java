package dev.inkboard.mealplan.domain;

import dev.inkboard.mealplan.widget.MealWidgetConfig;
import dev.inkboard.mealplan.widget.MealWidgetModel;
import dev.inkboard.mealplan.widget.MealWidgetView;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Meal plan use cases behind the REST API and the widget. Each public method runs in one transaction
 * (CDI {@code @Transactional}, joins the caller's transaction if there is one); in particular
 * {@link #copyWeek} reads, decides and writes in one go. Plain construction with repositories (tests)
 * works without a container.
 */
@ApplicationScoped
@Transactional
public class MealPlanService {

    private final MealEntryRepository entries;
    private final MealSlotRepository slots;

    /** For the CDI proxy only. */
    protected MealPlanService() {
        this.entries = null;
        this.slots = null;
    }

    @Inject
    public MealPlanService(MealEntryRepository entries, MealSlotRepository slots) {
        this.entries = Objects.requireNonNull(entries, "entries");
        this.slots = Objects.requireNonNull(slots, "slots");
    }

    /** The week view: active slots plus inactive slots that still have entries this week. */
    public WeekPlan week(IsoWeek week) {
        Map<String, MealSlot> slotById = slotsById();
        List<MealEntry> inWeek = entries.findBetween(week.monday(), week.sunday());
        List<MealSlot> shown = slotById.values().stream()
                .filter(s -> s.active() || inWeek.stream().anyMatch(e -> e.slotId().equals(s.id())))
                .sorted(MealSlot.ORDER)
                .toList();
        Map<LocalDate, Map<String, MealEntry>> byDate = new HashMap<>();
        for (MealEntry e : inWeek) {
            byDate.computeIfAbsent(e.date(), d -> new HashMap<>()).put(e.slotId(), e);
        }
        List<WeekPlan.Day> days = new ArrayList<>(7);
        for (LocalDate date : week.days().days()) {
            Map<String, MealEntry> ofDay = byDate.getOrDefault(date, Map.of());
            Map<String, MealEntry> ordered = new LinkedHashMap<>();
            for (MealSlot s : shown) {
                MealEntry e = ofDay.get(s.id());
                if (e != null) {
                    ordered.put(s.id(), e);
                }
            }
            days.add(new WeekPlan.Day(date, ordered));
        }
        return new WeekPlan(week, shown, days);
    }

    public Optional<MealEntry> find(LocalDate date, String slotId) {
        return entries.find(date, slotId);
    }

    /**
     * Creates or replaces the entry for a date and slot.
     *
     * @throws MealSlotNotFoundException if the slot does not exist
     * @throws IllegalArgumentException  if the slot is inactive or text/notes are invalid
     */
    public MealEntry save(LocalDate date, String slotId, String text, String notes) {
        // a concurrent delete of the slot is resolved by the foreign key (MealEntryRepository: the write then
        // fails with MealSlotNotFoundException, or the delete with MealSlotInUseException)
        MealSlot slot = slots.find(slotId).orElseThrow(() -> new MealSlotNotFoundException(slotId));
        if (!slot.active()) {
            throw new IllegalArgumentException("meal slot '" + slotId + "' is inactive");
        }
        MealEntry entry = new MealEntry(date, slotId, text, notes);
        entries.save(entry);
        return entry;
    }

    /**
     * Creates the entry only if the cell is still empty (create-only, for a client that saw it empty):
     * an entry saved meanwhile by another phone is never replaced.
     *
     * @return empty if created, else the entry that is there now
     * @throws MealSlotNotFoundException if the slot does not exist
     * @throws IllegalArgumentException  if the slot is inactive or text/notes are invalid
     */
    public Optional<MealEntry> create(LocalDate date, String slotId, String text, String notes) {
        MealSlot slot = slots.find(slotId).orElseThrow(() -> new MealSlotNotFoundException(slotId));
        if (!slot.active()) {
            throw new IllegalArgumentException("meal slot '" + slotId + "' is inactive");
        }
        MealEntry entry = new MealEntry(date, slotId, text, notes);
        if (entries.insertIfAbsent(entry)) {
            return Optional.empty();
        }
        return Optional.of(entries.find(date, slotId).orElseThrow(() -> new IllegalStateException(
                "meal entry " + entry.key() + " changed concurrently, please retry")));
    }

    /** Deletes an entry (also in an inactive slot). @return whether it existed */
    public boolean delete(LocalDate date, String slotId) {
        return entries.delete(date, slotId);
    }

    /** "Copy last week": copies the week before {@code target} onto it. */
    public CopyResult copyPreviousWeek(IsoWeek target, ConflictPolicy policy) {
        return copyWeek(target.previous(), target, policy);
    }

    /**
     * Copies every entry of {@code source} to the same weekday and slot of {@code target}.
     * Entries in inactive or unknown slots are skipped. Target entries with the same text and notes
     * count as unchanged, so repeating the copy changes nothing (idempotent for every policy). Target
     * entries without a source counterpart are left alone.
     *
     * <p>With {@link ConflictPolicy#SKIP_EXISTING} and {@link ConflictPolicy#FAIL}, free target slots are
     * written with {@link MealEntryRepository#insertIfAbsent}, so an entry saved concurrently by another
     * phone after the target week was read is never replaced (it becomes a skipped conflict, or a
     * {@link CopyConflictException} with {@code FAIL}). {@link ConflictPolicy#OVERWRITE} replaces by
     * definition.
     *
     * <p><b>MUST run inside one transaction</b> (the CDI integration declares it
     * {@code @Transactional}), and callers must not catch {@link CopyConflictException} inside that
     * transaction boundary: the rollback is what makes {@code FAIL} all-or-nothing. Map the exception to
     * 409 with an {@code ExceptionMapper}, which runs outside the transaction.
     *
     * @throws CopyConflictException with {@link ConflictPolicy#FAIL} if there are conflicts. Conflicts
     *         visible in the initial read are reported before anything is written; a conflict that
     *         appears concurrently during the writes is reported after some inserts, which the caller's
     *         transaction rolls back (runtime exception)
     */
    public CopyResult copyWeek(IsoWeek source, IsoWeek target, ConflictPolicy policy) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(policy, "policy");
        if (source.equals(target)) {
            throw new IllegalArgumentException("source and target week are the same: " + source);
        }
        Map<String, MealSlot> slotById = slotsById();
        long shift = ChronoUnit.DAYS.between(source.monday(), target.monday());

        Comparator<MealEntry> order = Comparator.comparing(MealEntry::date)
                .thenComparing(e -> slotById.get(e.slotId()), Comparator.nullsLast(MealSlot.ORDER))
                .thenComparing(MealEntry::slotId);
        List<MealEntry> sourceEntries = entries.findBetween(source.monday(), source.sunday()).stream()
                .sorted(order)
                .toList();
        Map<MealKey, MealEntry> existing = entries.findBetween(target.monday(), target.sunday()).stream()
                .collect(Collectors.toMap(MealEntry::key, Function.identity()));

        List<MealEntry> copied = new ArrayList<>();
        List<MealConflict> conflicts = new ArrayList<>();
        List<MealEntry> unchanged = new ArrayList<>();
        List<MealEntry> inactive = new ArrayList<>();
        for (MealEntry src : sourceEntries) {
            MealSlot slot = slotById.get(src.slotId());
            if (slot == null || !slot.active()) {
                inactive.add(src);
                continue;
            }
            MealEntry incoming = src.withDate(src.date().plusDays(shift));
            MealEntry there = existing.get(incoming.key());
            if (there == null) {
                copied.add(incoming);
            } else if (there.sameContentAs(incoming)) {
                unchanged.add(there);
            } else {
                conflicts.add(new MealConflict(incoming, there));
            }
        }

        // the slots written to must exist; a concurrent slot delete is resolved by the foreign key
        Stream.concat(copied.stream(), conflicts.stream().map(MealConflict::incoming))
                .map(MealEntry::slotId).distinct().sorted()
                .forEach(id -> slots.find(id).orElseThrow(() -> new MealSlotNotFoundException(id)));
        if (policy == ConflictPolicy.OVERWRITE) {
            copied.forEach(entries::save);
            conflicts.forEach(c -> entries.save(c.incoming()));
            return new CopyResult(source, target, copied, conflicts, List.of(), unchanged, inactive);
        }
        if (policy == ConflictPolicy.FAIL && !conflicts.isEmpty()) {
            throw new CopyConflictException(conflicts);
        }
        // Free slots are written insert-only: an entry another request saved after our read is never replaced.
        List<MealEntry> inserted = new ArrayList<>();
        List<MealConflict> skipped = new ArrayList<>(conflicts);
        for (MealEntry incoming : copied) {
            if (entries.insertIfAbsent(incoming)) {
                inserted.add(incoming);
                continue;
            }
            MealEntry there = entries.find(incoming.date(), incoming.slotId())
                    .orElseThrow(() -> new IllegalStateException(
                            "meal entry " + incoming.key() + " changed concurrently, please retry"));
            if (there.sameContentAs(incoming)) {
                unchanged.add(there);
            } else if (policy == ConflictPolicy.FAIL) {
                // the transaction rolls back the entries inserted so far
                throw new CopyConflictException(List.of(new MealConflict(incoming, there)));
            } else {
                skipped.add(new MealConflict(incoming, there));
            }
        }
        return new CopyResult(source, target, inserted, List.of(), skipped, unchanged, inactive);
    }

    /** Autocomplete from all past meals. */
    public List<MealSuggestion> suggest(String query, int limit) {
        return MealAutocomplete.build(entries.usageHistory()).suggest(query, limit);
    }

    /** Widget data for a render at {@code now} in {@code zone}. */
    public MealWidgetView widget(MealWidgetConfig config, Instant now, ZoneId zone, Locale locale) {
        ZoneId z = MealWeeks.zoneOrDefault(zone);
        DateRange range = config.range().resolve(now, z);
        return MealWidgetModel.build(entries.findBetween(range.start(), range.end()), slots.findAll(),
                config, now, z, locale);
    }

    private Map<String, MealSlot> slotsById() {
        return slots.findAll().stream().collect(Collectors.toMap(MealSlot::id, Function.identity()));
    }
}
