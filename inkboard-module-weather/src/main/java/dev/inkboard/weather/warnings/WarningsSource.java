package dev.inkboard.weather.warnings;

import java.io.IOException;

/** Fetches the current warnings of a location (production: {@link DwdWarningsSource}; tests: fakes). */
@FunctionalInterface
public interface WarningsSource {

    /** @return the deduplicated warnings with {@code fetchedAt} = now */
    WarningSet fetch(LocationKey location) throws IOException;
}
