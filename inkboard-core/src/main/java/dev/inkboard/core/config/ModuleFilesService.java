package dev.inkboard.core.config;

import dev.inkboard.spi.ModuleIds;
import dev.inkboard.spi.storage.ModuleFiles;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The core's implementation of {@link ModuleFiles}: {@code <data directory>/<module id>}. */
@ApplicationScoped
public class ModuleFilesService implements ModuleFiles {

    @Inject
    private DataDirectory dataDirectory;

    @Override
    public Path directory(String moduleId) {
        Path dir = dataDirectory.resolve(ModuleIds.requireValid(moduleId));
        try {
            return Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create the directory of module '" + moduleId + "': " + dir, e);
        }
    }
}
