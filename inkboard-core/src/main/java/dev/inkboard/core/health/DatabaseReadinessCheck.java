package dev.inkboard.core.health;

import dev.inkboard.core.InkboardStartup;
import dev.inkboard.core.db.DatabaseProbe;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponseBuilder;
import org.eclipse.microprofile.health.Readiness;

/**
 * {@code /health/ready}: UP only if a real query against the database works, all module
 * migrations were applied and the startup sequence has completed (startup tasks and the modules'
 * {@code InkboardStarted} observers, see {@link InkboardStartup}).
 *
 * <p>Logs state changes only, never every probe (the Docker healthcheck asks every 30 s): DOWN once at WARN (at INFO
 * while Inkboard is still starting), UP again at INFO. TomEE's own "Reporting DOWN status" ERROR line on every
 * probe is filtered in {@code conf/log4j2.xml}.
 */
@Readiness
@ApplicationScoped
public class DatabaseReadinessCheck implements HealthCheck {

    public static final String NAME = "database";

    private static final Logger LOG = LogManager.getLogger(DatabaseReadinessCheck.class);

    @Inject
    private DatabaseProbe probe;

    /** UP, DOWN or (before the first probe) null. */
    private final AtomicReference<Boolean> lastUp = new AtomicReference<>();

    @Override
    public HealthCheckResponse call() {
        DatabaseProbe.Result result = probe.check();
        boolean started = InkboardStartup.isStarted();
        boolean up = result.ok() && started;
        HealthCheckResponseBuilder response = HealthCheckResponse.named(NAME)
                .status(up)
                .withData("reachable", result.reachable())
                .withData("migrated", result.migrated())
                .withData("started", started);
        if (result.error() != null) {
            response.withData("error", result.error());
        }
        logTransition(up, started, result);
        return response.build();
    }

    private void logTransition(boolean up, boolean started, DatabaseProbe.Result result) {
        Boolean previous = lastUp.getAndSet(up);
        if (previous != null && previous == up) {
            return;
        }
        if (up) {
            if (previous != null) {
                LOG.info("Readiness UP again: database reachable, migrations applied");
            }
            return;
        }
        String detail = "Readiness DOWN: reachable=" + result.reachable() + ", migrated=" + result.migrated()
                + ", started=" + started + (result.error() == null ? "" : ", error=" + result.error());
        if (started) {
            LOG.warn(detail);
        } else {
            LOG.info(detail + " (Inkboard is still starting)");
        }
    }
}
