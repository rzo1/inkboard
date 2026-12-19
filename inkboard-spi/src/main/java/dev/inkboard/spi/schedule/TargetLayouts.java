package dev.inkboard.spi.schedule;

import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/**
 * Read-only view of what the targets show, provided by the core as a CDI bean: every target with its time zone and
 * the widgets on its enabled pages. Lets a module keep only the data fresh that some target actually renders, in
 * the zones those targets use (for example the transit prefetch). One database read per call: callers that ask
 * often cache the answer briefly.
 */
public interface TargetLayouts {

    /** @return all targets, each with the widgets of its enabled pages (possibly none) */
    List<TargetWidgets> targets();

    /**
     * @param targetId the target's id
     * @param zone     the target's time zone (wall times of windows refer to it)
     * @param widgets  the widgets on the target's enabled pages
     */
    record TargetWidgets(String targetId, ZoneId zone, List<PlacedWidget> widgets) {

        public TargetWidgets {
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(zone, "zone");
            widgets = List.copyOf(widgets);
        }
    }
}
