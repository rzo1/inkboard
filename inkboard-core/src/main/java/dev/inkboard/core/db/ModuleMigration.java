package dev.inkboard.core.db;

/**
 * One module's migration step.
 *
 * @param moduleId     the module id
 * @param location     Flyway classpath location, without the {@code classpath:} prefix; {@code null}
 *                     if the module has no migrations
 * @param historyTable name of the module's own Flyway schema history table
 */
public record ModuleMigration(String moduleId, String location, String historyTable) {
}
