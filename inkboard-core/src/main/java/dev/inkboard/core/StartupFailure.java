package dev.inkboard.core;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Ends the JVM when Inkboard cannot start, so the container's restart policy takes over instead of a Tomcat that
 * keeps running with nothing deployed (every URL 404, forever; Docker restarts only processes that exit).
 *
 * <p>The exit runs on its own thread after a short pause: the caller is usually inside TomEE's deployment (holding
 * its locks), which first has to fail and release them, and the log lines need a moment to reach the console.
 * Tomcat's shutdown hook then stops the server as for a SIGTERM.
 *
 * <p>Tests that deploy failing applications into their own JVM (tomee-embedded, ApplicationComposer) switch it off
 * with the system property {@value #EXIT_PROPERTY}{@code =false}; the distribution and the container image never
 * set it.
 */
public final class StartupFailure {

    /** System property; {@code false} keeps the JVM alive after a failed start (tests that share the JVM). */
    public static final String EXIT_PROPERTY = "inkboard.startup.exit-on-failure";

    private static final Logger LOG = LogManager.getLogger(StartupFailure.class);
    private static final AtomicBoolean EXITING = new AtomicBoolean();

    /** How the JVM ends; replaceable in tests only. */
    static volatile IntConsumer exit = System::exit;

    private StartupFailure() {
    }

    /** Whether a failed start ends the JVM (default) or only the deployment (tests). */
    public static boolean exitEnabled() {
        return !"false".equalsIgnoreCase(System.getProperty(EXIT_PROPERTY, "true").strip());
    }

    /**
     * Logs once that the JVM ends and ends it with status 1 about one second later. The caller has already logged
     * the reason (one ERROR line naming the setting or the failure).
     */
    public static void exitSoon() {
        if (!exitEnabled()) {
            LOG.warn("Not exiting the JVM after the failed start: {}=false", EXIT_PROPERTY);
            return;
        }
        if (!EXITING.compareAndSet(false, true)) {
            return;
        }
        LOG.error("Exiting with status 1 so that the container restart policy starts Inkboard again");
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(1_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exit.accept(1);
        }, "inkboard-exit");
        thread.setDaemon(false);
        thread.start();
    }
}
