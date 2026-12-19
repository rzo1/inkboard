package dev.inkboard.spi.storage;

import java.nio.file.Path;

/**
 * File storage of modules inside the data directory (caches of downloaded data and the like).
 * Implemented by the core; modules inject it.
 */
public interface ModuleFiles {

    /**
     * The directory of a module, {@code <data directory>/<module id>}; it exists when this method
     * returns.
     *
     * @param moduleId a valid module id ({@link dev.inkboard.spi.ModuleIds#isValid(String)})
     * @throws IllegalArgumentException if the id is not valid
     * @throws java.io.UncheckedIOException if the directory cannot be created
     */
    Path directory(String moduleId);
}
