package dev.inkboard.core.db;

import dev.inkboard.core.CoreModule;
import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides in which order the modules are migrated and where each module keeps its history.
 *
 * <p>Every module has its own version sequence (each starts at {@code V1}), so every module gets
 * its own Flyway schema history table {@code flyway_schema_history_<id>}. The core is migrated
 * first, the other modules follow in alphabetical order of their ids, which makes the order
 * independent of CDI discovery order.
 */
public final class MigrationPlan {

    static final String HISTORY_TABLE_PREFIX = "flyway_schema_history_";

    /** Plain relative classpath folders only: no scheme prefix, no "..", no wildcards. */
    private static final Pattern LOCATION = Pattern.compile("[A-Za-z0-9_]+(/[A-Za-z0-9_]+)*");

    private MigrationPlan() {
    }

    /**
     * @throws IllegalStateException if a module id or location is invalid or used twice
     */
    public static List<ModuleMigration> of(Iterable<? extends InkboardModule> modules) {
        List<ModuleMigration> plan = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<String> locations = new HashSet<>();
        for (InkboardModule module : modules) {
            String id = module.id();
            if (!ModuleIds.isValid(id)) {
                throw new IllegalStateException("Module " + module.getClass().getName()
                        + " has an invalid id: '" + id + "'");
            }
            if (!ids.add(id)) {
                throw new IllegalStateException("Duplicate module id: '" + id + "'");
            }
            String location = module.migrationLocation();
            if (location == null) {
                // a module without migrations
                plan.add(new ModuleMigration(id, null, HISTORY_TABLE_PREFIX + id));
                continue;
            }
            if (!LOCATION.matcher(location).matches()) {
                throw new IllegalStateException("Module '" + id + "' has an invalid migration location: '"
                        + location + "' (expected a classpath folder such as db/migration/" + id + ")");
            }
            if (!locations.add(location)) {
                throw new IllegalStateException("Migration location '" + location
                        + "' is used by more than one module");
            }
            plan.add(new ModuleMigration(id, location, HISTORY_TABLE_PREFIX + id));
        }
        plan.sort(Comparator
                .comparing((ModuleMigration m) -> !CoreModule.ID.equals(m.moduleId()))
                .thenComparing(ModuleMigration::moduleId));
        return List.copyOf(plan);
    }
}
