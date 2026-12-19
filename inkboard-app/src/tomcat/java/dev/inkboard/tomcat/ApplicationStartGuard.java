package dev.inkboard.tomcat;

import org.apache.catalina.Container;
import org.apache.catalina.Context;
import org.apache.catalina.Engine;
import org.apache.catalina.Lifecycle;
import org.apache.catalina.LifecycleEvent;
import org.apache.catalina.LifecycleListener;
import org.apache.catalina.Server;
import org.apache.catalina.Service;
import org.apache.juli.logging.Log;
import org.apache.juli.logging.LogFactory;

/**
 * Container-level guard against the "404 zombie": a server whose web application did not start. Declared in
 * {@code conf/server.xml}; lives in {@code lib/inkboard-tomcat.jar} (built by inkboard-app, no third-party classes).
 *
 * <p>Inkboard itself ends the JVM with status 1 when its own startup fails ({@code StartupFailure} in the core). This
 * listener covers what happens before any Inkboard code runs: the ROOT context fails to start (malformed
 * {@code web.xml}, a CDI deployment error found by OpenEJB, an unreadable WAR, OpenEJB not starting at all). Tomcat
 * would then keep running and answer 404 on every URL; in a container that is a process that never restarts.
 * When the server has started and the root application ({@code ""} context) is not available, the guard logs at
 * ERROR and exits the JVM with status 1, so the restart policy of the container applies (Docker {@code restart},
 * TrueNAS). The image's healthcheck (only HTTP 200 from {@code /health/ready} is healthy) is the second line.
 *
 * <p>{@code -Dinkboard.exitWithoutApplication=false} turns it off (diagnosing a broken deployment by hand).
 */
public class ApplicationStartGuard implements LifecycleListener {

    private static final Log LOG = LogFactory.getLog(ApplicationStartGuard.class);

    /** System property that disables the guard when set to {@code false}. */
    public static final String SWITCH = "inkboard.exitWithoutApplication";

    /** Path of the application that must be running: the ROOT context. */
    private String contextPath = "";

    public String getContextPath() {
        return contextPath;
    }

    /** {@code contextPath} attribute in server.xml; default {@code ""} (ROOT). */
    public void setContextPath(String contextPath) {
        this.contextPath = contextPath == null ? "" : contextPath;
    }

    @Override
    public void lifecycleEvent(LifecycleEvent event) {
        if (!Lifecycle.AFTER_START_EVENT.equals(event.getType()) || !(event.getLifecycle() instanceof Server server)) {
            return;
        }
        if ("false".equalsIgnoreCase(System.getProperty(SWITCH, "true").strip())) {
            return;
        }
        String problem = problem(server, contextPath);
        if (problem == null) {
            return;
        }
        LOG.error("Inkboard: " + problem + "; the server would only answer 404. Exiting with status 1 so the "
                + "container restarts (set -D" + SWITCH + "=false to keep it running for diagnosis)");
        // not on this thread: it is inside Server.start(), which the shutdown hook's stop() waits for
        Thread exit = new Thread(() -> System.exit(1), "inkboard-start-guard-exit");
        exit.setDaemon(false);
        exit.start();
    }

    /** Why the application is not running, or {@code null} if it is. */
    static String problem(Server server, String contextPath) {
        String name = contextPath.isEmpty() ? "ROOT" : contextPath;
        boolean found = false;
        for (Service service : server.findServices()) {
            Engine engine = service.getContainer();
            if (engine == null) {
                continue;
            }
            for (Container host : engine.findChildren()) {
                Container child = host.findChild(contextPath);
                if (child instanceof Context context) {
                    found = true;
                    if (context.getState().isAvailable()) {
                        return null;
                    }
                }
            }
        }
        return found ? "the web application " + name + " failed to start"
                : "the web application " + name + " is not deployed";
    }
}
