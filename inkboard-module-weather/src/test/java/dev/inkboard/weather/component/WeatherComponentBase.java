package dev.inkboard.weather.component;

import dev.inkboard.weather.WeatherModule;
import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import dev.inkboard.weather.rest.WeatherResource;
import dev.inkboard.weather.service.ForecastService;
import dev.inkboard.weather.service.StationAssignments;
import dev.inkboard.weather.service.StationOverrideRepository;
import dev.inkboard.weather.service.StationService;
import dev.inkboard.weather.service.WeatherConfig;
import dev.inkboard.weather.service.WeatherHttp;
import dev.inkboard.weather.service.WeatherLookupService;
import dev.inkboard.weather.service.WeatherScheduler;
import dev.inkboard.weather.widget.CurrentWeatherWidget;
import dev.inkboard.weather.widget.ForecastWeatherWidget;
import dev.inkboard.weather.widget.HourlyWeatherWidget;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.JaxbPersistenceFactory;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.flywaydb.core.Flyway;

/**
 * The weather module as an ApplicationComposer application: real CDI, JTA ({@code @Transactional}), the real
 * OpenJPA persistence unit of the module on container DataSources with the production names (PostgreSQL, one database per test class,
 * migrated by Flyway with the module's own migrations before the deployment), TomEE's
 * {@code ManagedScheduledExecutorService}, the real HTTP client against {@link DwdStub} on a loopback port. The
 * core's side of the SPI (targets, files, status page, clock) are {@link TestDoubles}.
 *
 * <p>REST resources are CDI beans and are called directly (TomEE 11 has no embedded HTTP server for
 * ApplicationComposer); over HTTP they are tested in {@code inkboard-app}.
 */
public abstract class WeatherComponentBase {

    protected static final DwdStub STUB;

    static {
        try {
            STUB = DwdStub.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    protected Path dataDir;

    @Module
    @Classes(cdi = true, value = {
            WeatherModule.class, WeatherConfig.class, WeatherHttp.class, StationService.class,
            StationOverrideRepository.class, StationAssignments.class, ForecastService.class, WeatherScheduler.class,
            WeatherLookupService.class, WeatherResource.class,
            CurrentWeatherWidget.class, HourlyWeatherWidget.class, ForecastWeatherWidget.class,
            TestDoubles.Targets.class, TestDoubles.Status.class, TestDoubles.Files_.class,
            TestDoubles.ClockProducer.class, TestDoubles.Starter.class})
    public WebApp app() {
        return new WebApp().contextRoot("weather");
    }

    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                WeatherModule.class.getResource("/META-INF/persistence.xml"));
    }

    /** Scheduler timing of this test class: seconds until the first tick and between ticks. */
    protected abstract int[] schedulerSeconds();

    /** The PostgreSQL database of this test class (one server per test JVM, see TestPostgres). */
    protected TestDatabase testDatabase() {
        return TestPostgres.database(getClass());
    }

    @Configuration
    public Properties configuration() throws IOException {
        dataDir = Files.createTempDirectory(Files.createDirectories(Path.of("target", "component-test")), "data-")
                .toAbsolutePath();
        TestDoubles.reset(dataDir);
        STUB.reset();
        System.setProperty("inkboard.weather.mosmix.base-url", STUB.mosmixBaseUrl());
        System.setProperty("inkboard.weather.catalog.url", STUB.catalogUrl());
        System.setProperty("inkboard.weather.scheduler.initial-delay-seconds", String.valueOf(schedulerSeconds()[0]));
        System.setProperty("inkboard.weather.scheduler.tick-seconds", String.valueOf(schedulerSeconds()[1]));

        TestDatabase db = testDatabase();
        // the core's target table as far as the weather migrations reference it (V2: override -> core_target)
        try (Connection c = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password());
                var statement = c.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS core_target (id VARCHAR(36) PRIMARY KEY)");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        TestDoubles.targetRows = id -> {
            try (Connection c = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password());
                    var statement = c.prepareStatement("INSERT INTO core_target (id) VALUES (?) ON CONFLICT DO NOTHING")) {
                statement.setString(1, id);
                statement.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        };
        Flyway.configure().dataSource(db.jdbcUrl(), db.user(), db.password()).locations("classpath:db/migration/weather")
                .table("flyway_history_weather").baselineOnMigrate(true).baselineVersion("0").load().migrate();
        return db.openEjbProperties();
    }

    /** A direct connection to the test database, outside the container (for checks). */
    protected Connection database() throws SQLException {
        TestDatabase db = testDatabase();
        return DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password());
    }
}
