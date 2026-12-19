package dev.inkboard.mealplan.widget;

import dev.inkboard.mealplan.domain.MealPlanService;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.domain.MealSlotService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

/**
 * Database reads of the widget, each in a transaction of its own ({@code REQUIRES_NEW}): a failing
 * read (it becomes the error box of the widget) must never mark a transaction of the caller
 * rollback-only, wherever the core renders from. Reads only the local database, never the network.
 */
@ApplicationScoped
@Transactional(Transactional.TxType.REQUIRES_NEW)
public class MealWidgetDataService implements MealWidgetData {

    @Inject
    private MealPlanService plan;

    @Inject
    private MealSlotService slots;

    @Override
    public List<MealSlot> slots() {
        return slots.all();
    }

    @Override
    public MealWidgetView view(MealWidgetConfig config, Instant now, ZoneId zone, Locale locale) {
        return plan.widget(config, now, zone, locale);
    }
}
