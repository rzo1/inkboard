package dev.inkboard.core;

/**
 * Work the core does once at startup, after the database migrations of all modules have run.
 * Implementations are CDI beans; a failure aborts the deployment.
 */
public interface StartupTask {

    /** Tasks run in ascending order. */
    default int order() {
        return 100;
    }

    void onStartup();
}
