package dev.inkboard.spi.schedule;

import java.time.ZoneId;
import java.util.List;

/**
 * Lets a module ask for denser Kindle refreshes at certain times of the week. Implemented as a CDI bean
 * (any scope); the core finds all of them and turns their windows plus the target's normal refresh hint
 * into the device's refresh schedule ({@code X-Inkboard-Schedule}: dense inside the windows, sparse
 * outside).
 *
 * <p>Called whenever a target's schedule is computed (each Kindle fetch, the status logic), so it must be
 * cheap, must not access the network and must not throw for bad configurations (return fewer windows
 * instead). The core limits what it can express: the device accepts at most 16 cron expressions, so many
 * windows are merged into fewer, wider ones (never narrower).
 */
public interface RefreshWindowSource {

    /** The contributing module (for logs). */
    String moduleId();

    /**
     * @param widgets the widgets of one of the target's enabled pages (all module's types; a source picks its own);
     *                the core asks per page and applies that page's date range and exclusivity to the result
     * @param zone    the target's time zone; windows are wall times in it
     * @return the windows in which the target should refresh more often; empty if none
     */
    List<RefreshWindow> refreshWindows(List<PlacedWidget> widgets, ZoneId zone);
}
