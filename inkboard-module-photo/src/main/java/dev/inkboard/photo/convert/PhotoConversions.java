package dev.inkboard.photo.convert;

import dev.inkboard.photo.image.ImageCodec;
import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.store.PhotoLibrary;
import dev.inkboard.spi.render.GrayPalette;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The one conversion path of the photo module, used by the widget (Kindle endpoint, previews, gallery) and by the
 * admin API's photo preview: cache lookup, otherwise master → {@link GrayConverter} → cache.
 *
 * <ul>
 *   <li><b>Cache</b>: {@link ConversionCache}, bounded by bytes.</li>
 *   <li><b>Single flight</b>: one conversion per key at a time; a second render of the same key waits for it at most
 *       {@link #WAIT} and then converts itself (rendering is never blocked longer than its own work).</li>
 *   <li><b>Precompute</b>: every <em>device</em> render (the Kindle's own fetch) remembers its "shape" (size, gray
 *       levels, options without the focal point; at most {@value #MAX_SHAPES}, the most recent ones). Previews
 *       (admin photo preview, layout editor, gallery) are never remembered: trying preview options must neither push
 *       the device's real shape out of the list nor multiply background work. After an upload or an edit of the
 *       focal point, the photo is converted for those shapes on the executor in the background, so the next device
 *       fetch finds it in the cache. Nothing is precomputed before a device has rendered the widget once.</li>
 * </ul>
 * No network is involved: the master comes from the database (or an in-memory library).
 */
public final class PhotoConversions {

    private static final Logger LOG = LogManager.getLogger(PhotoConversions.class);

    /** Default memory budget of converted pictures. */
    public static final long DEFAULT_CACHE_BYTES = 64L * 1024 * 1024;
    static final int MAX_SHAPES = 16;
    static final Duration WAIT = Duration.ofSeconds(5);

    /** Size, levels and options of a render, without the photo and its focal point. */
    record Shape(int width, int height, int levels, ConversionOptions options) {
    }

    private final ConversionCache cache;
    private final Executor background;
    private final ConcurrentHashMap<ConversionCache.Key, CompletableFuture<byte[]>> inflight = new ConcurrentHashMap<>();
    private final LinkedHashSet<Shape> shapes = new LinkedHashSet<>();
    /** Renders waiting for another render's conversion right now (tests observe the single flight with it). */
    private final java.util.concurrent.atomic.AtomicInteger waiting = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * @param background runs precomputations; {@code null}: no precomputation
     */
    public PhotoConversions(long cacheBytes, Executor background) {
        this.cache = new ConversionCache(cacheBytes);
        this.background = background;
    }

    public ConversionCache cache() {
        return cache;
    }

    /**
     * The photo converted for a {@code width x height} area of a target with {@code palette}: {@code width * height}
     * gray values, each one of the palette's levels.
     *
     * A preview render: the shape is not remembered for precomputation (see {@link #gray(Photo, int, int,
     * GrayPalette, ConversionOptions, PhotoLibrary, boolean)}).
     */
    public byte[] gray(Photo photo, int width, int height, GrayPalette palette, ConversionOptions options,
            PhotoLibrary library) {
        return gray(photo, width, height, palette, options, library, false);
    }

    /**
     * The photo converted for a {@code width x height} area of a target with {@code palette}: {@code width * height}
     * gray values, each one of the palette's levels.
     *
     * @param options the focal point is replaced by the photo's own
     * @param deviceRender whether this is the device's own fetch; only those shapes are precomputed after uploads
     * @throws NoSuchElementException if the library has no master for the photo
     */
    public byte[] gray(Photo photo, int width, int height, GrayPalette palette, ConversionOptions options,
            PhotoLibrary library, boolean deviceRender) {
        ConversionOptions effective = options.withFocal(photo.focalX(), photo.focalY());
        if (deviceRender) {
            remember(new Shape(width, height, palette.levels(), effective.withFocal(0.5, 0.5)));
        }
        ConversionCache.Key key = new ConversionCache.Key(photo.id(), width, height, palette.levels(), effective);
        Optional<byte[]> cached = cache.get(key);
        if (cached.isPresent()) {
            return cached.get();
        }
        long evictions = cache.evictions();
        CompletableFuture<byte[]> mine = new CompletableFuture<>();
        CompletableFuture<byte[]> running = inflight.putIfAbsent(key, mine);
        if (running != null) {
            waiting.incrementAndGet();
            try {
                return running.get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException | java.util.concurrent.ExecutionException e) {
                return convert(key, palette, library); // own work, not cached twice
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return convert(key, palette, library);
            } finally {
                waiting.decrementAndGet();
            }
        }
        try {
            byte[] gray = convert(key, palette, library);
            cache.put(key, gray, evictions); // not stored if the photo may have been deleted meanwhile
            mine.complete(gray);
            return gray;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inflight.remove(key, mine);
        }
    }

    private static byte[] convert(ConversionCache.Key key, GrayPalette palette, PhotoLibrary library) {
        byte[] master = library.master(key.photoId())
                .orElseThrow(() -> new NoSuchElementException("No master for photo " + key.photoId()));
        BufferedImage image = ImageCodec.readJpeg(master);
        return GrayConverter.convert(image, key.width(), key.height(), palette, key.options());
    }

    private void remember(Shape shape) {
        synchronized (shapes) {
            shapes.remove(shape);
            shapes.add(shape);
            if (shapes.size() > MAX_SHAPES) {
                shapes.remove(shapes.iterator().next());
            }
        }
    }

    /** Number of renders waiting for another render's conversion (tests). */
    int waiting() {
        return waiting.get();
    }

    /** The remembered shapes, oldest first (tests, status). */
    List<Shape> shapes() {
        synchronized (shapes) {
            return List.copyOf(shapes);
        }
    }

    /**
     * Converts the photo for every remembered shape in the background (after an upload or a focal point change).
     * Never throws; failures are logged.
     */
    public void precompute(Photo photo, PhotoLibrary library) {
        if (background == null || !photo.enabled()) {
            return;
        }
        List<Shape> todo;
        synchronized (shapes) {
            todo = new ArrayList<>(shapes);
        }
        if (todo.isEmpty()) {
            return;
        }
        try {
            background.execute(() -> {
                Set<String> done = new LinkedHashSet<>();
                for (Shape shape : todo) {
                    try {
                        gray(photo, shape.width(), shape.height(), new GrayPalette(shape.levels()), shape.options(),
                                library);
                        done.add(shape.width() + "x" + shape.height());
                    } catch (RuntimeException e) {
                        LOG.warn("Precomputing photo {} failed: {}", photo.id(), e.toString());
                        return;
                    }
                }
                LOG.debug("Photo {} precomputed for {}", photo.id(), done);
            });
        } catch (RuntimeException e) {
            // executor shut down or saturated: the next render converts on demand
            LOG.debug("Precompute of photo {} not scheduled: {}", photo.id(), e.toString());
        }
    }

    /** Forgets every converted picture of a photo. */
    public void evict(String photoId) {
        cache.evict(photoId);
    }
}
