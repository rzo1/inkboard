package dev.inkboard.mealplan;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The meal plan module: slots and entries (tables {@code mealplan_*}, migrations in
 * {@code db/migration/mealplan}), the admin/PWA REST API under {@code /api/admin/mealplan}
 * ({@code web.MealPlanResource}) and the widget {@code mealplan.week}.
 */
@ApplicationScoped
public class MealPlanModule implements InkboardModule {

    public static final String ID = "mealplan";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml}). */
    public static final String PERSISTENCE_UNIT = "inkboard-mealplan";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }
}
