package dev.inkboard.core;

import dev.inkboard.core.config.BootstrapConfig;
import dev.inkboard.core.config.DataDirectory;
import dev.inkboard.core.db.DataSourceProperties;
import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.spi.InkboardStarted;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.spi.util.Causes;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Destroyed;
import jakarta.enterprise.context.Initialized;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Application startup sequence: the database migrations of all modules, then the
 * {@link StartupTask}s (admin bootstrap, fonts, image plugins), then the {@link InkboardStarted}
 * event for the modules.
 *
 * <p><b>Database not reachable yet</b> (both containers start together after a reboot, the database is still in
 * crash recovery, ...): the first attempt runs during the deployment; if it fails because the database cannot
 * be used right now ({@link SqlStates#isTransientUnavailable}: class 08, refused or timed-out connection,
 * 57P01/57P02/57P03 of a stopping or starting server), the deployment finishes anyway and the
 * startup is retried on a background thread with backoff (1, 2, 4, 8, then every 10 s) for at most
 * {@code INKBOARD_DB_STARTUP_TIMEOUT} seconds (default 120). Meanwhile {@code /health/ready} answers 503 (not
 * started) and the REST API answers 503 {@code starting}. If the database is still not usable then, or any
 * other error ends the background startup, Inkboard logs one ERROR line and <b>exits the JVM with status 1</b>
 * ({@link StartupFailure}): the container's restart policy takes over instead of a server that stays up with
 * nothing working.
 *
 * <p>Any other failure of the first attempt (unusable data directory, failing migration, a failing
 * {@link InkboardStarted} observer) is logged at ERROR, aborts the deployment and also exits the JVM shortly
 * after: never a Tomcat that answers 404 on every URL forever. A transient database failure inside an
 * {@link InkboardStarted} observer is retried like one in the migrations; the retry fires the event again to all
 * observers, which are idempotent by contract.
 */
@ApplicationScoped
public class InkboardStartup {

    /** Marker of the startup log line; tests and the smoke check look for it. */
    public static final String STARTUP_MESSAGE = "Inkboard starting";

    /** MicroProfile Config key (environment {@code INKBOARD_DB_STARTUP_TIMEOUT}): seconds to wait for the database. */
    public static final String STARTUP_TIMEOUT = "inkboard.db.startup.timeout";

    static final Duration DEFAULT_STARTUP_TIMEOUT = Duration.ofSeconds(120);

    private static final Logger LOG = LogManager.getLogger(InkboardStartup.class);

    /** Whether the startup sequence completed (read by the REST filter: 503 {@code starting} before). */
    private static final AtomicBoolean STARTED = new AtomicBoolean();


    @Inject
    private ModuleMigrator migrator;

    @Inject
    private DataDirectory dataDirectory;

    @Inject
    private ModuleRegistry registry;

    @Inject
    private Jdbc jdbc;

    @Inject
    private Instance<StartupTask> startupTasks;

    @Inject
    private Event<InkboardStarted> started;

    @Inject
    private Clock clock;

    /*
     * Static, not per instance: OpenWebBeans calls the @Destroyed(ApplicationScoped) observer after the application
     * context is gone, on a fresh instance, so instance fields set there would never reach the retry thread.
     * GENERATION identifies the deployment: a retry thread only acts (starts, exits the JVM) while the generation
     * it captured is still the current one; onStop moves it on, so a thread of a stopped deployment never calls
     * System.exit, even if it is still in an attempt when a new deployment starts.
     */
    private static final AtomicLong GENERATION = new AtomicLong();

    private static volatile Thread retrying;

    /** The generation in which {@link InkboardStarted} was delivered to all observers without an error. */
    private static final AtomicLong FIRED_IN = new AtomicLong(-1);

    /** Whether the startup sequence (migrations, startup tasks, {@link InkboardStarted}) has completed. */
    public static boolean isStarted() {
        return STARTED.get();
    }

    void onStart(@Observes @Initialized(ApplicationScoped.class) Object event) {
        if (System.getProperty("java.awt.headless") == null) {
            // rendering never needs a display; must be set before the first AWT class is used
            System.setProperty("java.awt.headless", "true");
        }
        STARTED.set(false);
        long generation = GENERATION.incrementAndGet();
        LOG.info("{} (logging via {}, Java {})", STARTUP_MESSAGE,
                LogManager.getContext(false).getClass().getName(), Runtime.version());
        try {
            LOG.info("Data directory: {}", dataDirectory.path());
            LOG.info("Modules: {}; widget types: {}", registry.moduleIds(),
                    registry.widgetTypes().stream().map(WidgetType::id).toList());
            prepare();
            announce(generation);
        } catch (RuntimeException e) {
            if (!unreachable(e)) {
                // anything else (data directory, a failing migration, a module's start, a bug): no zombie server
                LOG.error("Inkboard cannot start: {}", describe(e), e);
                StartupFailure.exitSoon();
                throw e;
            }
            Duration timeout = startupTimeout();
            LOG.warn("Database not reachable at startup ({}); retrying for up to {} s, /health/ready stays down "
                    + "meanwhile", describe(e), timeout.toSeconds());
            retryInBackground(timeout, generation);
        }
    }

    /** The repeatable part of the startup: database check, migrations, startup tasks (all idempotent). */
    private void prepare() {
        logDatabase();
        migrator.migrateAll();
        for (StartupTask task : sorted(startupTasks)) {
            task.onStartup();
        }
    }

    /**
     * Fires {@link InkboardStarted} (modules seed defaults and start their schedulers now that their tables exist)
     * and marks the application as started. Once all observers succeeded it is never fired again in this
     * deployment. If an observer fails because the database is not available right now (57P01 of a restarting
     * server, a broken connection, ...), the caller treats it like a failed {@link #prepare()}: it retries, and the
     * retry fires the event again to <b>all</b> observers, also to those that already succeeded. Observers must
     * therefore be idempotent (contract in {@link InkboardStarted}; meal-plan seeding, the calendar refresher and
     * the weather scheduler are). Any other observer failure ends the start (exit).
     */
    private void announce(long generation) {
        if (FIRED_IN.get() == generation) {
            return;
        }
        started.fire(new InkboardStarted(clock.instant()));
        FIRED_IN.set(generation);
        STARTED.set(true);
        LOG.info("Inkboard started");
    }

    private static boolean current(long generation) {
        return GENERATION.get() == generation;
    }

    private void retryInBackground(Duration timeout, long generation) {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        long deadline = System.nanoTime() + timeout.toNanos();
        Thread thread = new Thread(() -> {
            long delay = 1_000;
            int attempt = 1;
            while (current(generation)) {
                try {
                    Thread.sleep(Math.min(delay, Math.max(0, (deadline - System.nanoTime()) / 1_000_000)));
                } catch (InterruptedException e) {
                    return; // undeployed
                }
                if (!current(generation)) {
                    return;
                }
                attempt++;
                try {
                    prepare();
                    if (!current(generation)) {
                        return;
                    }
                    announce(generation);
                } catch (RuntimeException e) {
                    if (!current(generation) || Thread.currentThread().isInterrupted()) {
                        LOG.info("Startup retry ended: the application is being stopped");
                        return;
                    }
                    if (!unreachable(e)) {
                        giveUp(generation, "startup failed: " + describe(e), e);
                        return;
                    }
                    if (System.nanoTime() >= deadline) {
                        giveUp(generation, "database still not reachable after " + timeout.toSeconds() + " s ("
                                + describe(e) + ")", null);
                        return;
                    }
                    LOG.warn("Database still not available (attempt {}): {}", attempt, describe(e));
                    delay = Math.min(delay * 2, 10_000);
                    continue;
                }
                LOG.info("Started after {} attempts", attempt);
                return;
            }
        }, "inkboard-startup-retry");
        thread.setContextClassLoader(loader);
        thread.setDaemon(true);
        retrying = thread;
        thread.start();
    }

    private static void giveUp(long generation, String reason, Throwable cause) {
        if (!current(generation)) {
            return; // a stopped deployment never ends the JVM
        }
        if (cause == null) {
            LOG.error("Inkboard cannot start: {}", reason);
        } else {
            LOG.error("Inkboard cannot start: {}", reason, cause);
        }
        StartupFailure.exitSoon();
    }

    /**
     * The database is not available right now but may be in a moment (refused, timed out, broken connection, no
     * pool connection, server stopping/restarting/starting up: {@link SqlStates#isTransientUnavailable}). The
     * first attempt during deployment and every retry use this one classification.
     */
    static boolean unreachable(Throwable e) {
        if (SqlStates.isTransientUnavailable(e)) {
            return true;
        }
        return Causes.has(e, java.net.ConnectException.class, java.net.UnknownHostException.class,
                java.net.SocketTimeoutException.class);
    }

    /** Exception types and SQL state only: driver messages may contain host names, never the password. */
    private static String describe(Throwable e) {
        List<Throwable> chain = Causes.chain(e);
        for (Throwable cause : chain) {
            if (cause instanceof java.sql.SQLException sql && sql.getSQLState() != null) {
                return sql.getClass().getSimpleName() + " state " + sql.getSQLState();
            }
        }
        return chain.isEmpty() ? "" : chain.getLast().getClass().getSimpleName();
    }

    static Duration startupTimeout() {
        return BootstrapConfig.value(STARTUP_TIMEOUT).map(String::strip).filter(v -> !v.isEmpty()).map(v -> {
            try {
                return Duration.ofSeconds(Math.max(1, Long.parseLong(v)));
            } catch (NumberFormatException e) {
                LOG.warn("{} must be a number of seconds; using {} s", STARTUP_TIMEOUT,
                        DEFAULT_STARTUP_TIMEOUT.toSeconds());
                return DEFAULT_STARTUP_TIMEOUT;
            }
        }).orElse(DEFAULT_STARTUP_TIMEOUT);
    }

    /** One line with what the pool really connected to; a failure is left to the migrations, which follow. */
    private void logDatabase() {
        String database = jdbc.withConnection(connection -> {
            java.sql.DatabaseMetaData meta = connection.getMetaData();
            // the URL without its query (options; a password could be there)
            return meta.getDatabaseProductName() + " " + meta.getDatabaseProductVersion() + " at "
                    + DataSourceProperties.forLog(meta.getURL()) + " as " + meta.getUserName();
        });
        LOG.info("Database: {}", database);
    }

    private static List<StartupTask> sorted(Instance<StartupTask> tasks) {
        List<StartupTask> list = new ArrayList<>();
        tasks.forEach(list::add);
        list.sort(Comparator.comparingInt(StartupTask::order).thenComparing(task -> task.getClass().getName()));
        return list;
    }

    /**
     * Static on purpose: OpenWebBeans calls a non-static {@code @Destroyed(ApplicationScoped)} observer on a fresh
     * instance created after the application context is gone, i.e. it resolves and injects every field again
     * (migrator, registry, jdbc, clock, ...) while the deployment's beans are being torn down. In component tests
     * that occasionally ended in {@code UnsatisfiedResolution java.time.Clock} for this class. Only static state is
     * touched here, so no instance (and no injection) is needed.
     */
    static void onStop(@Observes @Destroyed(ApplicationScoped.class) Object event) {
        GENERATION.incrementAndGet(); // the retry thread of this deployment must not act any more
        Thread thread = retrying;
        retrying = null;
        if (thread != null && thread != Thread.currentThread()) {
            thread.interrupt();
            try {
                // bounded: an attempt in progress ends at the latest with the driver's connect/socket timeout
                thread.join(30_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (thread.isAlive()) {
                LOG.warn("The startup retry thread did not end within 30 s; it will not act any more");
            }
        }
        STARTED.set(false);
        LOG.info("Inkboard stopping");
    }
}
