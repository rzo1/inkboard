package dev.inkboard.core.target;

import dev.inkboard.core.StartupTask;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Startup: pages from before Flyway core V5 get the grid stamp their layout version was made on
 * ({@link TargetService#backfillLayoutGrids}), so a layout save without {@code grid} is checked for
 * them too. Idempotent; a no-op once every page is stamped.
 */
@ApplicationScoped
public class LayoutGridBackfill implements StartupTask {

    private static final Logger LOG = LogManager.getLogger(LayoutGridBackfill.class);

    @Inject
    private TargetService targets;

    @Override
    public void onStartup() {
        int stamped = targets.backfillLayoutGrids();
        if (stamped > 0) {
            LOG.info("Layout grid of {} page(s) from before the upgrade set to their target's grid", stamped);
        }
    }
}
