package dev.inkboard.photo.convert;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Converted photos in memory, least recently used out, bounded by the total size of the stored gray pictures (one
 * byte per pixel: a full-page photo of the Kindle Paperwhite 3 is about 1.5 MB). Thread-safe; the conversion itself
 * runs outside the lock.
 */
public final class ConversionCache {

    /**
     * One converted picture: which photo, the pixel size, the number of gray levels and every option (including the
     * focal point) that changes the result. The master of a photo changes only when it is turned, and turning
     * evicts the photo (like a focal point edit), so its id identifies it.
     */
    public record Key(String photoId, int width, int height, int levels, ConversionOptions options) {

        public Key {
            Objects.requireNonNull(photoId, "photoId");
            Objects.requireNonNull(options, "options");
        }
    }

    private final long maxBytes;
    private long bytes;
    /** Counts {@link #evict} calls: a conversion that overlapped one is not stored ({@link #put(Key, byte[], long)}). */
    private long evictions;
    private final LinkedHashMap<Key, byte[]> entries = new LinkedHashMap<>(16, 0.75f, true);

    public ConversionCache(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    public synchronized Optional<byte[]> get(Key key) {
        return Optional.ofNullable(entries.get(key));
    }

    public synchronized boolean contains(Key key) {
        return entries.containsKey(key);
    }

    /** The current eviction count, read before a conversion starts. */
    public synchronized long evictions() {
        return evictions;
    }

    /**
     * Stores a picture unless a photo was evicted since {@code evictionsBefore} ({@link #evictions()} before the
     * conversion began): the converted picture may belong to a photo deleted meanwhile, and a deleted photo's data
     * must not stay in memory. Evictions are rare (delete, focal point edit); the next render converts again.
     *
     * @return whether the picture was stored
     */
    public synchronized boolean put(Key key, byte[] gray, long evictionsBefore) {
        if (evictions != evictionsBefore) {
            return false;
        }
        put(key, gray);
        return entries.containsKey(key);
    }

    /** Stores a picture; pictures larger than the whole budget are not kept. */
    public synchronized void put(Key key, byte[] gray) {
        if (gray.length > maxBytes) {
            return;
        }
        byte[] old = entries.put(key, gray);
        if (old != null) {
            bytes -= old.length;
        }
        bytes += gray.length;
        Iterator<Map.Entry<Key, byte[]>> eldest = entries.entrySet().iterator();
        while (bytes > maxBytes && eldest.hasNext()) {
            Map.Entry<Key, byte[]> entry = eldest.next();
            bytes -= entry.getValue().length;
            eldest.remove();
        }
    }

    /** Drops every picture of a photo (deleted, turned, or its focal point changed). */
    public synchronized void evict(String photoId) {
        evictions++;
        Iterator<Map.Entry<Key, byte[]>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Key, byte[]> entry = it.next();
            if (entry.getKey().photoId().equals(photoId)) {
                bytes -= entry.getValue().length;
                it.remove();
            }
        }
    }

    public synchronized long bytes() {
        return bytes;
    }

    public synchronized int size() {
        return entries.size();
    }
}
