package dev.inkboard.core.testsupport;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.InkboardStartup;
import dev.inkboard.core.auth.AdminAccountService;
import dev.inkboard.core.auth.AdminBootstrap;
import dev.inkboard.core.auth.AuthService;
import dev.inkboard.core.config.DataDir;
import dev.inkboard.core.config.DataDirectory;
import dev.inkboard.core.config.ModuleFilesService;
import dev.inkboard.core.db.DataSources;
import dev.inkboard.core.db.DatabaseProbe;
import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.kindle.RefreshHintSchedule;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.net.OutboundGuard;
import dev.inkboard.core.person.PersonService;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.security.AesGcmSecretCipher;
import dev.inkboard.core.settings.SettingsService;
import dev.inkboard.core.status.DataSourceStatusRegistry;
import dev.inkboard.core.target.TargetDirectoryService;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.WidgetValidator;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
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
import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;

/**
 * The core as an ApplicationComposer application: real CDI (with the module extension), JTA
 * ({@code @Transactional}) and the real OpenJPA
 * persistence unit ({@code META-INF/persistence.xml} of the core) on container-provided
 * DataSources under the production names, pointing to a PostgreSQL database of its own (one server
 * per test JVM, one database per test class, {@link TestPostgres}) that is migrated by Flyway at startup. Declared the standard OpenEJB way (openejb properties with
 * {@code new://Resource?type=javax.sql.DataSource}, {@code JtaManaged}).
 *
 * <p>No JAX-RS: TomEE 11 no longer ships OpenEJB's embedded HTTP server ({@code openejb-http}), so
 * the REST layer is tested end to end with tomee-embedded in {@code inkboard-app}.
 *
 * <p>Differences to production: the application's clock is {@link TestClock}, and the fixture
 * modules/widgets and {@link TxProbeBean} of the tests are part of the deployment.
 */
public abstract class ComponentTestBase {

    /** Bootstrap password of the admin account in component tests. */
    public static final String BOOTSTRAP_PASSWORD = "bootstrap-secret";

    /** The application resolves and creates its data directory at startup; the default /data is not for tests. */
    protected static final Path DATA_DIR;

    static {
        try {
            DATA_DIR = Files.createTempDirectory(Files.createDirectories(Path.of("target", "component-test")), "data-")
                    .toAbsolutePath().normalize();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        System.setProperty(DataDir.PROPERTY, DATA_DIR.toString());
        System.setProperty(AdminBootstrap.PROPERTY, BOOTSTRAP_PASSWORD);
    }

    @Module
    @Classes(cdi = true, value = {
            // core, as in production
            InkboardStartup.class, CoreModule.class, DataSources.class, ModuleMigrator.class, ModuleRegistry.class,
            DatabaseProbe.class, DataDirectory.class, AesGcmSecretCipher.class, SettingsService.class,
            AdminAccountService.class, AdminBootstrap.class, AuthService.class, TargetService.class,
            WidgetValidator.class, RenderService.class, KindleService.class, RefreshHintSchedule.class, DataSourceStatusRegistry.class,
            TargetDirectoryService.class, ModuleFilesService.class, dev.inkboard.core.target.LayoutGridBackfill.class,
            PersonService.class, OutboundGuard.class, dev.inkboard.core.backup.BackupService.class,
            ClockWidget.class, BatteryWidget.class, TextWidget.class,
            // test doubles and fixtures
            TestClock.class, TxProbeBean.class, FixtureModule.class, NoMigrationsModule.class,
            FixtureWidgets.Hello.class, FixtureWidgets.Failing.class,
            FixtureHooks.Recording.class, FixtureHooks.Failing.class, FlakyStartedObserver.class})
    public WebApp app() {
        return new WebApp().contextRoot("inkboard");
    }

    /** The real persistence unit of the core, read from its persistence.xml. */
    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                CoreModule.class.getResource("/META-INF/persistence.xml"));
    }

    @Configuration
    public Properties configuration() {
        // again right before each deployment: another test of the same JVM may have changed them
        System.setProperty(DataDir.PROPERTY, DATA_DIR.toString());
        System.setProperty(AdminBootstrap.PROPERTY, BOOTSTRAP_PASSWORD);
        // one PostgreSQL database per test class (one server per test JVM, see TestPostgres)
        return TestPostgres.database(getClass()).openEjbProperties();
    }

    /** The database of this test class. */
    protected TestDatabase database() {
        return TestPostgres.database(getClass());
    }
}
