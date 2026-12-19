package dev.inkboard.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ModuleIdsTest {

    @ParameterizedTest
    @ValueSource(strings = {"core", "calendar", "weather", "mealplan", "a", "mod_2", "x1"})
    void acceptsLowerCaseIdentifiers(String id) {
        assertThat(ModuleIds.isValid(id)).isTrue();
        assertThat(ModuleIds.requireValid(id)).isEqualTo(id);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "Core", "1core", "_core", "core-x", "core.x", "core x", "core;drop",
            "kalenderä", "a23456789012345678901234567890123"})
    void rejectsEverythingElse(String id) {
        assertThat(ModuleIds.isValid(id)).isFalse();
        assertThatIllegalArgumentException().isThrownBy(() -> ModuleIds.requireValid(id));
    }

    @Test
    void acceptsTheMaximumLength() {
        assertThat(ModuleIds.isValid("a2345678901234567890123456789012")).isTrue();
    }

    @Test
    void defaultMigrationLocationFollowsTheConvention() {
        assertThat(ModuleIds.defaultMigrationLocation("calendar")).isEqualTo("db/migration/calendar");
        assertThatIllegalArgumentException().isThrownBy(() -> ModuleIds.defaultMigrationLocation("../etc"));
    }
}
