package dev.inkboard.photo.convert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.photo.image.ImageCodec;
import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.store.PhotoLibrary;
import dev.inkboard.spi.render.GrayPalette;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PhotoConversionsTest {

    static final String ID = "00000000-0000-4000-8000-000000000001";

    static Photo photo(String id, double focalX) {
        return new Photo(id, "", null, "", List.of(), List.of(), true, focalX, 0.5, 400, 300, 1, 0, Instant.EPOCH,
                Instant.EPOCH);
    }

    /** A library with one master that counts how often it was read. */
    static class CountingLibrary implements PhotoLibrary {
        final AtomicInteger reads = new AtomicInteger();
        final byte[] master;

        CountingLibrary() {
            BufferedImage image = GrayConverterTest.photo(400, 300);
            int[] rgb = image.getRGB(0, 0, 400, 300, null, 0, 400);
            master = ImageCodec.writeJpeg(400, 300, rgb, 0.9f);
        }

        @Override
        public List<Photo> enabledPhotos() {
            return List.of(PhotoConversionsTest.photo(ID, 0.5));
        }

        @Override
        public int count() {
            return 1;
        }

        @Override
        public Optional<Photo> photo(String id) {
            return Optional.of(PhotoConversionsTest.photo(id, 0.5));
        }

        @Override
        public Optional<byte[]> master(String id) {
            reads.incrementAndGet();
            return ID.equals(id) ? Optional.of(master) : Optional.empty();
        }
    }

    @Test
    void conversionsAreCachedPerPhotoSizeLevelsAndOptions() {
        CountingLibrary library = new CountingLibrary();
        PhotoConversions conversions = new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, null);
        GrayPalette palette = new GrayPalette(16);
        byte[] first = conversions.gray(photo(ID, 0.5), 120, 80, palette, ConversionOptions.DEFAULT, library);
        byte[] again = conversions.gray(photo(ID, 0.5), 120, 80, palette, ConversionOptions.DEFAULT, library);
        assertThat(again).isSameAs(first);
        assertThat(library.reads).hasValue(1);
        // another focal point, size or level count is another picture
        conversions.gray(photo(ID, 0.2), 120, 80, palette, ConversionOptions.DEFAULT, library);
        conversions.gray(photo(ID, 0.5), 121, 80, palette, ConversionOptions.DEFAULT, library);
        conversions.gray(photo(ID, 0.5), 120, 80, new GrayPalette(4), ConversionOptions.DEFAULT, library);
        assertThat(library.reads).hasValue(4);
        assertThat(conversions.cache().size()).isEqualTo(4);
        conversions.evict(ID);
        assertThat(conversions.cache().size()).isZero();
        assertThat(conversions.cache().bytes()).isZero();
    }

    @Test
    void theCacheIsBoundedByBytes() {
        ConversionCache cache = new ConversionCache(1000);
        for (int i = 0; i < 10; i++) {
            cache.put(new ConversionCache.Key("p" + i, 10, 30, 16, ConversionOptions.DEFAULT), new byte[300]);
        }
        assertThat(cache.bytes()).isLessThanOrEqualTo(1000);
        assertThat(cache.size()).isEqualTo(3);
        assertThat(cache.contains(new ConversionCache.Key("p9", 10, 30, 16, ConversionOptions.DEFAULT))).isTrue();
        assertThat(cache.contains(new ConversionCache.Key("p0", 10, 30, 16, ConversionOptions.DEFAULT))).isFalse();
        cache.put(new ConversionCache.Key("huge", 10, 30, 16, ConversionOptions.DEFAULT), new byte[2000]);
        assertThat(cache.size()).isEqualTo(3);
    }

    @Test
    void aMissingMasterFails() {
        PhotoConversions conversions = new PhotoConversions(1 << 20, null);
        assertThatThrownBy(() -> conversions.gray(photo("00000000-0000-4000-8000-000000000009", 0.5), 10, 10,
                new GrayPalette(16), ConversionOptions.DEFAULT, new CountingLibrary()))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void uploadsArePrecomputedForTheShapesWidgetsRendered() {
        CountingLibrary library = new CountingLibrary();
        List<Runnable> tasks = new ArrayList<>();
        PhotoConversions conversions = new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, tasks::add);
        GrayPalette palette = new GrayPalette(16);
        String other = "00000000-0000-4000-8000-000000000002";
        // nothing rendered yet: nothing to precompute
        conversions.precompute(photo(ID, 0.5), library);
        assertThat(tasks).isEmpty();

        conversions.gray(photo(ID, 0.5), 200, 100, palette, ConversionOptions.DEFAULT, library, true);
        conversions.gray(photo(ID, 0.5), 50, 60, palette, ConversionOptions.DEFAULT, library, true);
        assertThat(conversions.shapes()).hasSize(2);

        PhotoLibrary second = new CountingLibrary() {
            @Override
            public Optional<byte[]> master(String id) {
                return Optional.of(master);
            }
        };
        conversions.precompute(photo(other, 0.7), second);
        assertThat(tasks).hasSize(1);
        tasks.getFirst().run();
        assertThat(conversions.cache().contains(new ConversionCache.Key(other, 200, 100, 16,
                ConversionOptions.DEFAULT.withFocal(0.7, 0.5)))).isTrue();
        assertThat(conversions.cache().contains(new ConversionCache.Key(other, 50, 60, 16,
                ConversionOptions.DEFAULT.withFocal(0.7, 0.5)))).isTrue();
    }

    @Test
    void previewRendersAreNotRememberedForPrecompute() {
        CountingLibrary library = new CountingLibrary();
        List<Runnable> tasks = new ArrayList<>();
        PhotoConversions conversions = new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, tasks::add);
        GrayPalette palette = new GrayPalette(16);
        conversions.gray(photo(ID, 0.5), 300, 200, palette, ConversionOptions.DEFAULT, library, true);
        // a session of preview options: many shapes, none of them device renders
        for (int w = 1; w <= 2 * PhotoConversions.MAX_SHAPES; w++) {
            conversions.gray(photo(ID, 0.5), 10 + w, 20, palette, ConversionOptions.DEFAULT, library, false);
            conversions.gray(photo(ID, 0.5), 10 + w, 30, palette, ConversionOptions.DEFAULT, library);
        }
        assertThat(conversions.shapes()).singleElement()
                .satisfies(shape -> assertThat(shape.width()).isEqualTo(300));
        conversions.precompute(photo("00000000-0000-4000-8000-000000000002", 0.5), library);
        assertThat(tasks).hasSize(1);
    }

    @Test
    void concurrentRendersOfTheSameKeyConvertOnce() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountingLibrary base = new CountingLibrary();
        PhotoLibrary slow = new CountingLibrary() {
            @Override
            public Optional<byte[]> master(String id) {
                reads.incrementAndGet();
                inside.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Optional.of(base.master);
            }
        };
        PhotoConversions conversions = new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, null);
        GrayPalette palette = new GrayPalette(16);
        byte[][] results = new byte[2][];
        Thread first = Thread.ofVirtual().start(() -> results[0] = conversions.gray(photo(ID, 0.5), 80, 60, palette,
                ConversionOptions.DEFAULT, slow));
        inside.await();
        Thread second = Thread.ofVirtual().start(() -> results[1] = conversions.gray(photo(ID, 0.5), 80, 60, palette,
                ConversionOptions.DEFAULT, slow));
        // release the first conversion only once the second render really waits for it (not after a fixed sleep,
        // which could let the second render find the finished result in the cache and prove nothing)
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (conversions.waiting() == 0) {
            assertThat(System.nanoTime()).as("second render waiting for the first").isLessThan(deadline);
            assertThat(second.isAlive()).as("second render still running").isTrue();
            Thread.onSpinWait();
            Thread.sleep(1);
        }
        assertThat(((CountingLibrary) slow).reads).hasValue(1);
        release.countDown();
        first.join();
        second.join();
        assertThat(results[1]).isEqualTo(results[0]);
        assertThat(((CountingLibrary) slow).reads).hasValue(1);
    }

    @Test
    void aConversionRunningWhileThePhotoIsDeletedIsNotCached() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountingLibrary base = new CountingLibrary();
        PhotoLibrary slow = new CountingLibrary() {
            @Override
            public Optional<byte[]> master(String id) {
                inside.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Optional.of(base.master);
            }
        };
        PhotoConversions conversions = new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, null);
        Thread render = Thread.ofVirtual().start(() -> conversions.gray(photo(ID, 0.5), 80, 60, new GrayPalette(16),
                ConversionOptions.DEFAULT, slow));
        inside.await();
        conversions.evict(ID); // the photo is deleted while its conversion runs
        release.countDown();
        render.join();
        assertThat(conversions.cache().size()).isZero();
        // a conversion that starts after the eviction is cached again (the photo still exists in this library)
        conversions.gray(photo(ID, 0.5), 80, 60, new GrayPalette(16), ConversionOptions.DEFAULT, base);
        assertThat(conversions.cache().size()).isEqualTo(1);
    }
}
