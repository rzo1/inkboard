package dev.inkboard.messages.component;

import dev.inkboard.core.CoreModule;
import dev.inkboard.testsupport.TestPostgres;
import dev.inkboard.core.InkboardStartup;
import dev.inkboard.core.auth.AdminAccountService;
import dev.inkboard.core.auth.AdminBootstrap;
import dev.inkboard.core.auth.AuthService;
import dev.inkboard.core.config.DataDir;
import dev.inkboard.core.config.DataDirectory;
import dev.inkboard.core.db.DataSources;
import dev.inkboard.core.db.DatabaseProbe;
import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.kindle.RefreshHintSchedule;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.person.PersonService;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.render.WidgetPreviewService;
import dev.inkboard.core.security.AesGcmSecretCipher;
import dev.inkboard.core.settings.SettingsService;
import dev.inkboard.core.status.DataSourceStatusRegistry;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.WidgetValidator;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.messages.MessagesModule;
import dev.inkboard.messages.store.MessageService;
import dev.inkboard.messages.store.MessagesPersonHook;
import dev.inkboard.messages.web.MessagesResource;
import dev.inkboard.messages.widget.MessageWidget;
import dev.inkboard.messages.widget.RefreshCounter;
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
 * The core plus the messages module as an ApplicationComposer application, like the WAR: real CDI
 * (module discovery by the core's extension), JTA, both OpenJPA persistence units (core and
 * messages, read from their persistence.xml) on container DataSources with the production names,
 * a PostgreSQL database of its own (TestPostgres) migrated by Flyway at startup (core and messages migrations), and the
 * core's render pipeline and preview service. Declared like the core's component tests.
 *
 * <p>No HTTP: TomEE 11 has no embedded HTTP server for ApplicationComposer;
 * the resource is called directly here and over HTTP in the app's {@code MessagesIT}.
 */
public abstract class MessagesComponentTestBase {

    public static final String BOOTSTRAP_PASSWORD = "bootstrap-secret";

    protected static final Path DATA_DIR;

    static {
        try {
            DATA_DIR = Files.createTempDirectory(Files.createDirectories(Path.of("target", "component-test")), "data-")
                    .toAbsolutePath().normalize();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Module
    @Classes(cdi = true, value = {
            // core, as in production (with the test clock instead of ClockProducer)
            InkboardStartup.class, CoreModule.class, DataSources.class, ModuleMigrator.class, ModuleRegistry.class,
            DatabaseProbe.class, DataDirectory.class, AesGcmSecretCipher.class, SettingsService.class,
            AdminAccountService.class, AdminBootstrap.class, AuthService.class, TargetService.class,
            WidgetValidator.class, RenderService.class, WidgetPreviewService.class, KindleService.class,
            RefreshHintSchedule.class, DataSourceStatusRegistry.class, PersonService.class,
            ClockWidget.class, BatteryWidget.class, TextWidget.class,
            // the messages module
            MessagesModule.class, MessageService.class, MessageWidget.class, RefreshCounter.class,
            MessagesResource.class, MessagesPersonHook.class,
            TestClock.class})
    public WebApp app() {
        return new WebApp().contextRoot("inkboard");
    }

    @Module
    public Persistence corePersistence() throws Exception {
        return unit(CoreModule.PERSISTENCE_UNIT);
    }

    @Module
    public Persistence messagesPersistence() throws Exception {
        return unit(MessagesModule.PERSISTENCE_UNIT);
    }

    /** The persistence.xml (of the core jar or of this module) that declares the unit. */
    private static Persistence unit(String name) throws Exception {
        java.util.Enumeration<java.net.URL> files = MessagesModule.class.getClassLoader()
                .getResources("META-INF/persistence.xml");
        while (files.hasMoreElements()) {
            Persistence persistence = JaxbPersistenceFactory.getPersistence(Persistence.class, files.nextElement());
            if (persistence.getPersistenceUnit().stream().anyMatch(unit -> name.equals(unit.getName()))) {
                return persistence;
            }
        }
        throw new IllegalStateException("persistence unit " + name + " not found");
    }

    @Configuration
    public Properties configuration() {
        System.setProperty(DataDir.PROPERTY, DATA_DIR.toString());
        System.setProperty(AdminBootstrap.PROPERTY, BOOTSTRAP_PASSWORD);
        // one PostgreSQL database per test class (one server per test JVM, see TestPostgres)
        return TestPostgres.database(getClass()).openEjbProperties();
    }
}
