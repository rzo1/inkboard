package dev.inkboard.mealplan.testsupport;

import dev.inkboard.mealplan.domain.InMemoryMealEntryRepository;
import dev.inkboard.mealplan.domain.InMemoryMealSlotRepository;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealPlanService;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.domain.MealSlotService;
import dev.inkboard.mealplan.widget.MealWidgetConfig;
import dev.inkboard.mealplan.widget.MealWidgetData;
import dev.inkboard.mealplan.widget.MealWidgetView;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Widget data on the in-memory repositories, through the production services (no container): for
 * widget tests and the gallery. Remembers every view it handed out and can be switched to fail.
 */
public class InMemoryWidgetData implements MealWidgetData {

    public final InMemoryMealEntryRepository entries = new InMemoryMealEntryRepository();
    public final InMemoryMealSlotRepository slots = new InMemoryMealSlotRepository();
    public final List<MealWidgetView> views = new ArrayList<>();
    public volatile RuntimeException failure;

    private final MealPlanService plan = new MealPlanService(entries, slots);
    private final MealSlotService slotService = new MealSlotService(slots, entries);

    public InMemoryWidgetData(Collection<MealSlot> slots, Collection<MealEntry> entries) {
        slots.forEach(this.slots::save);
        this.entries.with(List.copyOf(entries));
    }

    @Override
    public List<MealSlot> slots() {
        if (failure != null) {
            throw failure;
        }
        return slotService.all();
    }

    @Override
    public MealWidgetView view(MealWidgetConfig config, Instant now, ZoneId zone, Locale locale) {
        if (failure != null) {
            throw failure;
        }
        MealWidgetView view = plan.widget(config, now, zone, locale);
        synchronized (views) {
            views.add(view);
        }
        return view;
    }

    public MealWidgetView lastView() {
        synchronized (views) {
            return views.get(views.size() - 1);
        }
    }
}
