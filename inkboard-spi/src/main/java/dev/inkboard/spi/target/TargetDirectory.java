package dev.inkboard.spi.target;

import java.util.List;
import java.util.Optional;

/**
 * Read access to the configured targets for modules (implemented by the core, injected by modules).
 * Each call reads the current state from the database; nothing is cached for the caller. Not meant
 * for a widget's {@code render}: widgets get their target from the render context.
 */
public interface TargetDirectory {

    /** All targets, ordered by name. */
    List<TargetInfo> targets();

    /** One target, or empty if there is no target with this id. */
    Optional<TargetInfo> target(String id);
}
