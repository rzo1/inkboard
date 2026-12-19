package dev.inkboard.photo.store;

import java.util.List;
import java.util.Optional;

/**
 * What the widget reads: the photos and their masters. Implemented by {@link PhotoService} (database); tests and the
 * screenshot gallery use in-memory implementations.
 */
public interface PhotoLibrary {

    /** The enabled photos in rotation order (oldest upload first, then id). */
    List<Photo> enabledPhotos();

    /** Number of photos, enabled or not. */
    int count();

    Optional<Photo> photo(String id);

    /** The stored master (sRGB JPEG), if the photo exists. */
    Optional<byte[]> master(String id);
}
