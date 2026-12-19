package dev.inkboard.core.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import dev.inkboard.spi.InkboardModule;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class MigrationPlanTest {

    private record Module(String id, String migrationLocation) implements InkboardModule {

        static Module of(String id) {
            return new Module(id, "db/migration/" + id);
        }
    }

    @Test
    void coreComesFirstThenAlphabeticalRegardlessOfDiscoveryOrder() {
        List<ModuleMigration> plan = MigrationPlan.of(List.of(
                Module.of("weather"), Module.of("calendar"), Module.of("core"), Module.of("mealplan"),
                Module.of("alpha")));

        assertThat(plan).extracting(ModuleMigration::moduleId)
                .containsExactly("core", "alpha", "calendar", "mealplan", "weather");
    }

    @Test
    void everyModuleGetsItsOwnHistoryTableAndLocation() {
        List<ModuleMigration> plan = MigrationPlan.of(List.of(Module.of("core"), Module.of("calendar")));

        assertThat(plan).containsExactly(
                new ModuleMigration("core", "db/migration/core", "flyway_schema_history_core"),
                new ModuleMigration("calendar", "db/migration/calendar", "flyway_schema_history_calendar"));
    }

    @Test
    void anEmptyModuleListGivesAnEmptyPlan() {
        assertThat(MigrationPlan.of(List.of())).isEmpty();
    }

    @Test
    void thePlanIsImmutable() {
        List<ModuleMigration> plan = MigrationPlan.of(List.of(Module.of("core")));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> plan.add(plan.get(0)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void duplicateIdsAreRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> MigrationPlan.of(List.of(
                        new Module("calendar", "db/migration/calendar"),
                        new Module("calendar", "db/migration/other"))))
                .withMessageContaining("Duplicate module id")
                .withMessageContaining("calendar");
    }

    @Test
    void sharedLocationsAreRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> MigrationPlan.of(List.of(
                        new Module("calendar", "db/migration/shared"),
                        new Module("weather", "db/migration/shared"))))
                .withMessageContaining("used by more than one module");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "Calendar", "cal-endar", "cal endar", "1cal", "x\"; DROP TABLE core_setting; --"})
    void invalidIdsAreRejected(String id) {
        assertThatIllegalStateException()
                .isThrownBy(() -> MigrationPlan.of(List.of(new Module(id, "db/migration/x"))))
                .withMessageContaining("invalid id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "classpath:db/migration/x", "filesystem:/tmp/x", "/db/migration/x",
            "db/migration/x/", "db/../secret", "db//x", "db/migration/*", "db\\migration\\x"})
    void invalidLocationsAreRejected(String location) {
        assertThatIllegalStateException()
                .isThrownBy(() -> MigrationPlan.of(List.of(new Module("x", location))))
                .withMessageContaining("invalid migration location");
    }

    @Test
    void aModuleWithoutMigrationsHasNoLocation() {
        assertThat(MigrationPlan.of(List.of(new Module("x", null))))
                .containsExactly(new ModuleMigration("x", null, "flyway_schema_history_x"));
    }
}
