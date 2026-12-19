package dev.inkboard.mealplan.testsupport;

import dev.inkboard.core.CoreModule;
import dev.inkboard.testsupport.TestPostgres;
import dev.inkboard.core.InkboardStartup;
import dev.inkboard.core.config.DataDir;
import dev.inkboard.core.config.DataDirectory;
import dev.inkboard.core.db.DataSources;
import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.mealplan.MealPlanModule;
import dev.inkboard.mealplan.domain.MealPlanService;
import dev.inkboard.mealplan.domain.MealSlotService;
import dev.inkboard.mealplan.persistence.JdbcMealEntryRepository;
import dev.inkboard.mealplan.persistence.JpaMealSlotRepository;
import dev.inkboard.mealplan.startup.MealPlanStartup;
import dev.inkboard.mealplan.web.MealPlanResource;
import dev.inkboard.mealplan.widget.MealWeekWidget;
import dev.inkboard.mealplan.widget.MealWidgetDataService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.JaxbPersistenceFactory;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;

/**
 * The meal plan module as an ApplicationComposer application, wired like in production: the core's
 * startup (module discovery extension, Flyway migrations of core and mealplan on the non-JTA
 * DataSource), the module's CDI beans, its real OpenJPA persistence unit and the JDBC helper on the
 * JTA DataSource, container-provided DataSources under the production names on a PostgreSQL
 * database per test class (declared the standard OpenEJB way:
 * {@code new://Resource?type=javax.sql.DataSource}, {@code JtaManaged}).
 *
 * <p>The REST resource is a CDI bean here and is called directly (TomEE 11 has no embedded HTTP
 * server for ApplicationComposer; HTTP is covered by {@code MealPlanIT} in inkboard-app). Differences
 * to production: {@link MovableClock} instead of the core's clock producer, and {@link TxRunner}.
 */
public abstract class MealPlanComponentTestBase {

    protected static final Path DATA_DIR;

    static {
        try {
            DATA_DIR = Files.createTempDirectory(Files.createDirectories(Path.of("target", "component-test")), "data-")
                    .toAbsolutePath().normalize();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        System.setProperty(DataDir.PROPERTY, DATA_DIR.toString());
    }

    @Module
    @Classes(cdi = true, value = {
            // core: startup, module discovery, migrations, DataSources and the JDBC helper producer
            InkboardStartup.class, CoreModule.class, DataSources.class, ModuleMigrator.class, ModuleRegistry.class,
            DataDirectory.class,
            // the module, as in production
            MealPlanModule.class, MealPlanStartup.class, MealPlanService.class, MealSlotService.class,
            JpaMealSlotRepository.class, JdbcMealEntryRepository.class, MealWidgetDataService.class,
            MealWeekWidget.class, MealPlanResource.class,
            // test doubles
            MovableClock.class, TxRunner.class})
    public WebApp app() {
        return new WebApp().contextRoot("inkboard");
    }

    /** The real persistence unit of the module, read from its persistence.xml. */
    @Module
    public Persistence persistence() throws Exception {
        return modulePersistence();
    }

    @Configuration
    public Properties configuration() {
        return containerProperties(getClass().getSimpleName());
    }

    /** The module's persistence unit (for test classes that declare their own deployment). */
    public static Persistence modulePersistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                MealPlanModule.class.getResource("/META-INF/persistence.xml"));
    }

    /** DataSources on a PostgreSQL database of its own per key (for test classes with their own deployment). */
    public static Properties containerProperties(String database) {
        System.setProperty(DataDir.PROPERTY, DATA_DIR.toString());
        return TestPostgres.database(database).openEjbProperties();
    }
}
