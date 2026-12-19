package dev.inkboard.mealplan.startup;

import dev.inkboard.mealplan.domain.MealSlotService;
import dev.inkboard.spi.InkboardStarted;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Seeds the default slots (Frühstück / Mittagessen / Abendessen, English names Breakfast / Lunch /
 * Dinner) at application start if no slot exists at all.
 *
 * <p>Observes the SPI's {@link InkboardStarted}, which the core fires after the Flyway migrations of all
 * modules, also when the database was not reachable at first and the core's startup was retried in the
 * background (the CDI {@code @Initialized} event would come too early then, before any table exists). The
 * module needs no core class for this (it depends on the SPI only). A failure aborts the startup like a
 * failing migration does.
 */
@ApplicationScoped
public class MealPlanStartup {

    private static final Logger LOG = LogManager.getLogger(MealPlanStartup.class);

    @Inject
    private MealSlotService slots;

    void onStart(@Observes InkboardStarted event) {
        if (slots.ensureDefaults()) {
            LOG.info("Meal plan: default slots created");
        }
    }
}
