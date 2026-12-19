package dev.inkboard.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.ModuleIds;
import org.junit.jupiter.api.Test;

class CalendarModuleTest {

    @Test
    void hasAValidIdAndItsMigrationsOnTheClasspath() {
        CalendarModule module = new CalendarModule();

        assertThat(module.id()).isEqualTo("calendar");
        assertThat(ModuleIds.isValid(module.id())).isTrue();
        assertThat(module.migrationLocation()).isEqualTo("db/migration/calendar");
        assertThat(CalendarModule.class.getClassLoader().getResource("db/migration/calendar/V1__calendar.sql"))
                .isNotNull();
    }
}
