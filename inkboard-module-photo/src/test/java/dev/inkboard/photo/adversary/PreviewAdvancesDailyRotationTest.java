package dev.inkboard.photo.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.photo.convert.PhotoConversions;
import dev.inkboard.photo.demo.PhotoDemoData;
import dev.inkboard.photo.store.PhotoLibrary;
import dev.inkboard.photo.widget.PhotoWidget;
import dev.inkboard.photo.widget.RefreshCounter;
import dev.inkboard.photo.widget.RotationMemory;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Adversary round 2: the persisted rotation round ("photo rotation keeps its round") is advanced and stored by every
 * render, including admin previews. The layout editor's preview pane has a "preview at" date-time field
 * ({@code at=}): previewing the page for another day (say the 26th, to check the Christmas page) stores that day's
 * step and marks a photo as shown that the Kindle never showed. The Kindle's next real day then advances again, so
 * the device skips that photo for the whole round and its sequence depends on what the owner previewed. The
 * "on every refresh" mode protects against exactly this (RefreshCounter: previews read, only device fetches advance);
 * the daily mode does not. Expected: a preview never changes the device's rotation.
 */
class PreviewAdvancesDailyRotationTest {

    private static final Instant DAY0 = Instant.parse("2026-12-20T11:00:00Z");
    private static final JsonObject CONFIG = Json.createObjectBuilder().add("mode", "day").add("showCaption", false)
            .build();

    /** Remembers the photo of the last stored state. */
    private static final class Recording implements RotationMemory {
        private final RotationMemory inner = RotationMemory.inMemory();
        String last;

        @Override
        public Optional<State> load(String key) {
            Optional<State> state = inner.load(key);
            state.ifPresent(s -> last = s.current());
            return state;
        }

        @Override
        public void store(String key, State state) {
            last = state.current();
            inner.store(key, state);
        }
    }

    private static RenderContext ctx(Instant at, boolean device) {
        RenderTarget target = new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), null,
                null);
        return RenderContext.builder(target).clock(Clock.fixed(at, ZoneOffset.UTC)).targetId("kitchen")
                .deviceRender(device).build();
    }

    private static String render(PhotoWidget widget, Recording memory, Instant at, boolean device) {
        BufferedImage canvas = new BufferedImage(200, 150, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = canvas.createGraphics();
        widget.render(g, new Rectangle(0, 0, 200, 150), CONFIG, ctx(at, device));
        g.dispose();
        return memory.last;
    }

    private static List<String> deviceDays(boolean previewInBetween) {
        PhotoLibrary library = PhotoDemoData.library();
        Recording memory = new Recording();
        PhotoWidget widget = new PhotoWidget(library, new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, null),
                new RefreshCounter(), memory);
        int count = library.enabledPhotos().size();
        List<String> shown = new ArrayList<>();
        shown.add(render(widget, memory, DAY0, true));
        if (previewInBetween) {
            // the owner checks in the layout editor what the page will look like in three days
            render(widget, memory, DAY0.plus(3, ChronoUnit.DAYS), false);
        }
        for (int d = 1; d < count; d++) {
            shown.add(render(widget, memory, DAY0.plus(d, ChronoUnit.DAYS), true));
        }
        return shown;
    }

    @Test
    void aPreviewForAnotherDayDoesNotChangeWhatTheKindleShows() {
        List<String> control = deviceDays(false);
        assertThat(control).doesNotHaveDuplicates();
        assertThat(deviceDays(true)).as("the Kindle's photos of one round, after one preview for another day")
                .isEqualTo(control);
    }
}
