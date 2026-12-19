package dev.inkboard.weather;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.ModuleIds;
import org.junit.jupiter.api.Test;

class WeatherModuleTest {

    @Test
    void hasAValidIdAndShipsItsMigrations() {
        WeatherModule module = new WeatherModule();

        assertThat(module.id()).isEqualTo("weather");
        assertThat(ModuleIds.isValid(module.id())).isTrue();
        assertThat(module.migrationLocation()).isEqualTo("db/migration/weather");
        assertThat(WeatherModule.class.getClassLoader().getResource("db/migration/weather/V1__weather_station_override.sql"))
                .isNotNull();
    }
}
