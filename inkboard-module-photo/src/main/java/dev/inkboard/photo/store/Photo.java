package dev.inkboard.photo.store;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * A stored photo (metadata; the image bytes are separate, see {@link PhotoLibrary#master}).
 *
 * @param id          UUID
 * @param caption     shown in the caption band, {@code ""} for none
 * @param takenOn     the day it was taken (from EXIF, editable), or {@code null}
 * @param album       album name, {@code ""} for none
 * @param tags        normalized tags
 * @param persons     ids of persons on the photo (person markers), in no particular order
 * @param enabled     only enabled photos are shown by the widget
 * @param focalX      focal point of the crop, 0..1 from the left
 * @param focalY      focal point of the crop, 0..1 from the top
 * @param width       master width in pixels
 * @param height      master height in pixels
 * @param masterBytes size of the stored master
 * @param version     optimistic lock version
 */
public record Photo(String id, String caption, LocalDate takenOn, String album, List<String> tags, List<Long> persons,
        boolean enabled, double focalX, double focalY, int width, int height, int masterBytes, int version,
        Instant created, Instant updated) {

    public Photo {
        Objects.requireNonNull(id, "id");
        caption = caption == null ? "" : caption;
        album = album == null ? "" : album;
        tags = List.copyOf(tags);
        persons = List.copyOf(persons);
        Objects.requireNonNull(created, "created");
        Objects.requireNonNull(updated, "updated");
    }

    /**
     * Editable metadata, validated by the caller.
     *
     * @param takenOn may be {@code null}
     */
    public record Data(String caption, LocalDate takenOn, String album, List<String> tags, List<Long> persons,
            boolean enabled, double focalX, double focalY) {

        public Data {
            caption = caption == null ? "" : caption;
            album = album == null ? "" : album;
            tags = List.copyOf(tags);
            persons = List.copyOf(persons);
            if (!(focalX >= 0 && focalX <= 1 && focalY >= 0 && focalY <= 1)) {
                throw new IllegalArgumentException("focal point outside 0..1");
            }
        }
    }
}
