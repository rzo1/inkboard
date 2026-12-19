package dev.inkboard.mealplan;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.ModuleIds;
import org.junit.jupiter.api.Test;

class MealPlanModuleTest {

    @Test
    void hasAValidIdAndShipsItsMigrations() {
        MealPlanModule module = new MealPlanModule();

        assertThat(module.id()).isEqualTo("mealplan");
        assertThat(ModuleIds.isValid(module.id())).isTrue();
        assertThat(module.migrationLocation()).isEqualTo("db/migration/mealplan");
        assertThat(MealPlanModule.class.getClassLoader().getResource("db/migration/mealplan/V1__mealplan.sql"))
                .as("the migration location exists on the class path").isNotNull();
    }
}
