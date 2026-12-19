package dev.inkboard.photo.web;

import dev.inkboard.photo.convert.PhotoConversionService;
import dev.inkboard.photo.image.PhotoNormalizer;
import dev.inkboard.photo.image.QuarterTurn;
import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.store.PhotoService;
import dev.inkboard.photo.store.PhotoSettings;
import dev.inkboard.spi.web.ApiError;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * An upload from start to stored photo: one at a time (decoding takes up to
 * {@value PhotoNormalizer#DECODE_BUDGET_PIXELS} pixels of heap, a progressive JPEG up to
 * {@value PhotoNormalizer#PROGRESSIVE_MAX_COEFFICIENT_BYTES} bytes of native coefficient memory), normalization outside any database transaction,
 * then one transaction for the metadata and the bytes, then background precomputation for the widget sizes in use.
 *
 * <p>An upload that arrives while another one is processed is refused at once ({@code 503 busy}, Retry-After 2 s;
 * the web app waits and sends it again) instead of waiting: the request guard has already released its buffering
 * permit, so a waiting request would keep its body (twice: guard buffer and JAX-RS copy) in memory beyond the
 * guard's bound of two upload bodies.
 */
@ApplicationScoped
public class PhotoUploads {

    private static final Logger LOG = LogManager.getLogger(PhotoUploads.class);

    private final Semaphore slot = new Semaphore(1, true);

    @Inject
    private PhotoService photos;

    @Inject
    private PhotoSettings settings;

    @Inject
    private PhotoConversionService conversions;

    /**
     * @param album   album of the new photo ({@code ""} for none), already validated
     * @param enabled whether the new photo takes part in the rotation at once
     */
    public Photo upload(byte[] body, String album, boolean enabled) {
        PhotoSettings.Values limits = settings.values();
        if (!slot.tryAcquire()) {
            throw new ApiError(503, "busy", "Another photo is being processed, please retry", List.of(), 2);
        }
        PhotoNormalizer.Normalized image;
        long started = System.nanoTime();
        try {
            image = PhotoNormalizer.normalize(body, limits.maxUploadBytes(), limits.maxPixels());
        } finally {
            slot.release();
        }
        Photo created = photos.create(image, new Photo.Data("", image.takenOn().orElse(null), album, List.of(),
                List.of(), enabled, 0.5, 0.5));
        LOG.info("Photo {} stored: {} x {} {}JPEG upload, {} x {} master, {} bytes, {} ms", created.id(),
                image.source().width(), image.source().height(), image.source().progressive() ? "progressive " : "",
                image.width(), image.height(), image.master().length,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        conversions.conversions().precompute(created, photos);
        return created;
    }

    /**
     * Turns a stored photo clockwise by {@code degrees} (90, 180, 270) in the same single processing slot as uploads
     * (decoding and encoding the master takes about as much heap as an upload): decoding and encoding run outside any
     * database transaction, then one transaction replaces the bytes and the metadata if {@code version} is still the
     * current one. The converted pictures of the photo are dropped and precomputed again.
     *
     * @throws ApiError 503 {@code busy} while another photo is processed
     * @throws PhotoService.NotFoundException if there is no such photo
     * @throws PhotoService.ConflictException if the photo changed meanwhile
     */
    public Photo rotate(String id, int version, int degrees) {
        Photo current = photos.photo(id).orElseThrow(() -> ApiError.notFound("Photo"));
        if (current.version() != version) {
            throw new PhotoService.ConflictException(current);
        }
        if (!slot.tryAcquire()) {
            throw new ApiError(503, "busy", "Another photo is being processed, please retry", List.of(), 2);
        }
        QuarterTurn.Turned turned;
        long started = System.nanoTime();
        try {
            byte[] master = photos.master(id).orElseThrow(() -> ApiError.notFound("Photo"));
            turned = QuarterTurn.turn(master, degrees);
        } finally {
            slot.release();
        }
        double[] focal = QuarterTurn.focal(current.focalX(), current.focalY(), degrees);
        Photo updated = photos.replaceImage(id, version, turned, focal[0], focal[1]);
        conversions.conversions().evict(id);
        LOG.info("Photo {} turned by {}°: {} x {}, {} ms", id, degrees, updated.width(), updated.height(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        conversions.conversions().precompute(updated, photos);
        return updated;
    }
}
