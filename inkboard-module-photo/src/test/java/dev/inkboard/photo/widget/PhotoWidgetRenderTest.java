package dev.inkboard.photo.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.module.ModuleCatalog;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.GrayImages;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.photo.PhotoModule;
import dev.inkboard.photo.convert.PhotoConversions;
import dev.inkboard.photo.demo.PhotoDemoData;
import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.store.PhotoLibrary;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import jakarta.json.Json;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The widget through the core's real render pipeline (the one of the Kindle endpoint): exact gray levels survive the
 * pipeline's quantization, caption band, empty states, rotation, determinism.
 */
class PhotoWidgetRenderTest {

    static final Person ANNA = new Person(1, "Anna", "AN", new PersonMarker(3, PersonMarker.Style.SOLID), 0, true);
    static final Person BEN = new Person(2, "Ben", "BE", new PersonMarker(9, PersonMarker.Style.SOLID), 1, true);
    static final Instant NOON = Instant.parse("2026-12-19T11:00:00Z");

    static PhotoLibrary library;
    static PhotoConversions conversions;

    @BeforeAll
    static void demo() {
        library = PhotoDemoData.library();
        conversions = new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, null);
    }

    static PhotoWidget widget(PhotoLibrary photos) {
        return new PhotoWidget(photos, conversions, new RefreshCounter());
    }

    static RenderContext ctx(int rotation, Instant at, String targetId) {
        return ctx(rotation, at, targetId, false);
    }

    /** {@code device}: the Kindle's own fetch (the only render that moves a rotation on). */
    static RenderContext ctx(int rotation, Instant at, String targetId, boolean device) {
        boolean turned = rotation == 90 || rotation == 270;
        RenderTarget target = new RenderTarget(turned ? 1448 : 1072, turned ? 1072 : 1448, rotation, 16,
                Locale.GERMANY, ZoneId.of("Europe/Berlin"), null, null);
        return RenderContext.builder(target).clock(Clock.fixed(at, ZoneOffset.UTC)).targetId(targetId)
                .persons(List.of(ANNA, BEN)).deviceRender(device).build();
    }

    static PageRenderer renderer(PhotoWidget widget) {
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), new PhotoModule()),
                List.of(widget), location -> true);
        assertThat(result.problems()).isEmpty();
        return new PageRenderer(new ModuleRegistry(result.catalog()));
    }

    static Set<Integer> grays(BufferedImage image) {
        Set<Integer> values = new TreeSet<>();
        for (byte b : ((DataBufferByte) image.getRaster().getDataBuffer()).getData()) {
            values.add(b & 0xFF);
        }
        return values;
    }

    private static WidgetData widgetData(String config, int w, int h) {
        return new WidgetData("w1", PhotoWidget.ID, 0, 0, w, h, config);
    }

    @Test
    void theConvertedPixelsReachThePageUnchanged() {
        PhotoWidget widget = widget(library);
        RenderContext ctx = ctx(0, NOON, "kitchen");
        String config = "{\"mode\":\"fixed\",\"photo\":\"" + PhotoDemoData.SUNSET + "\",\"showCaption\":false}";
        BufferedImage cell = renderer(widget).renderWidget(widgetData(config, 12, 8), ctx, FooterSettings.DEFAULT);
        int gap = ctx.px(8);
        Rectangle inner = new Rectangle(gap, gap, cell.getWidth() - 2 * gap, cell.getHeight() - 2 * gap);
        Photo sunset = library.photo(PhotoDemoData.SUNSET).orElseThrow();
        byte[] expected = conversions.gray(sunset, inner.width, inner.height, ctx.palette(),
                PhotoWidgetConfig.of(Json.createReader(new java.io.StringReader(config)).readObject()).options(),
                library);
        byte[] pixels = ((DataBufferByte) cell.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < inner.height; y++) {
            for (int x = 0; x < inner.width; x++) {
                int actual = pixels[(inner.y + y) * cell.getWidth() + inner.x + x] & 0xFF;
                if (actual != (expected[y * inner.width + x] & 0xFF)) {
                    throw new AssertionError("pixel " + x + "," + y + " changed by the pipeline: " + actual);
                }
            }
        }
        assertThat(grays(cell)).hasSizeLessThanOrEqualTo(16).hasSizeGreaterThan(10)
                .allMatch(value -> value % 17 == 0);
    }

    @Test
    void aFullPageWithCaptionHasAtMostSixteenGraysInEveryRotation() {
        PhotoWidget widget = widget(library);
        String config = "{\"showDate\":true}";
        for (int rotation : new int[] {0, 90, 180, 270}) {
            RenderContext ctx = ctx(rotation, NOON, "kitchen");
            BufferedImage page = renderer(widget).renderPage(List.of(widgetData(config, 12, 12)), ctx,
                    FooterSettings.DEFAULT);
            boolean turned = rotation == 90 || rotation == 270;
            assertThat(page.getWidth()).isEqualTo(turned ? 1072 : 1072);
            assertThat(page.getHeight()).isEqualTo(1448);
            assertThat(page.getType()).isEqualTo(BufferedImage.TYPE_BYTE_GRAY);
            assertThat(grays(page)).hasSizeLessThanOrEqualTo(16).allMatch(value -> value % 17 == 0);
            assertThat(GrayImages.toPng(page)).isNotEmpty();
        }
    }

    @Test
    void theDarkCaptionBandIsBlackWithTheMarkersOfThePersonsOnThePhoto() {
        PhotoWidget widget = widget(library);
        RenderContext ctx = ctx(0, NOON, "kitchen");
        BufferedImage canvas = new BufferedImage(800, 600, BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g = canvas.createGraphics();
        Photo outing = library.photo(PhotoDemoData.OUTING).orElseThrow();
        PhotoWidgetConfig dark = PhotoWidgetConfig.of(Json.createObjectBuilder().add("showDate", true).build());
        Rectangle band = PhotoWidget.caption(g, new Rectangle(0, 0, 800, 600), outing, dark, ctx);
        g.dispose();
        assertThat(band).isNotNull();
        assertThat(band.y + band.height).isEqualTo(600);
        assertThat(band.height).isLessThan(240);
        assertThat(canvas.getRaster().getSample(2, band.y + 2, 0)).isZero();
        assertThat(PhotoWidget.captionContent(outing, dark, ctx).text())
                .isEqualTo("Ausflug zur Burg · 20. September 2026");
        assertThat(PhotoWidget.captionContent(outing, dark, ctx).persons()).containsExactly(ANNA, BEN);

        PhotoWidgetConfig light = PhotoWidgetConfig.of(Json.createObjectBuilder().add("captionStyle", "light")
                .add("showPersons", false).build());
        BufferedImage other = new BufferedImage(800, 600, BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g2 = other.createGraphics();
        Rectangle lightBand = PhotoWidget.caption(g2, new Rectangle(0, 0, 800, 600), outing, light, ctx);
        g2.dispose();
        assertThat(other.getRaster().getSample(2, lightBand.y + lightBand.height - 2, 0)).isEqualTo(255);

        // nothing to say: no band
        PhotoWidgetConfig none = PhotoWidgetConfig.of(Json.createObjectBuilder().add("showCaption", false)
                .add("showPersons", false).build());
        assertThat(PhotoWidget.caption(canvas.createGraphics(), new Rectangle(0, 0, 800, 600), outing, none, ctx))
                .isNull();
        // a flat widget: the band would take too much of it
        assertThat(PhotoWidget.caption(canvas.createGraphics(), new Rectangle(0, 0, 800, 60), outing, dark, ctx))
                .isNull();
    }

    @Test
    void withoutPhotosTheWidgetShowsTheUploadHint() {
        PhotoLibrary empty = new PhotoLibrary() {
            @Override
            public List<Photo> enabledPhotos() {
                return List.of();
            }

            @Override
            public int count() {
                return 0;
            }

            @Override
            public Optional<Photo> photo(String id) {
                return Optional.empty();
            }

            @Override
            public Optional<byte[]> master(String id) {
                return Optional.empty();
            }
        };
        RenderContext ctx = ctx(0, NOON, "kitchen");
        BufferedImage cell = renderer(widget(empty)).renderWidget(widgetData("{}", 6, 4), ctx, FooterSettings.DEFAULT);
        Set<Integer> values = grays(cell);
        assertThat(values).contains(0, 255);
        assertThat(PhotoModule.texts().get(Locale.GERMAN, "empty.none.title")).isEqualTo("Noch keine Fotos");
        assertThat(PhotoModule.texts().get(Locale.GERMAN, "empty.none.detail"))
                .isEqualTo("In der Weboberfläche unter Fotos hochladen.");
        assertThat(PhotoModule.texts().get(Locale.ENGLISH, "empty.none.title")).isEqualTo("No photos yet");
    }

    @Test
    void theDailyPhotoChangesWithTheDayAndIsStableWithinIt() {
        PhotoWidget widget = widget(library);
        PageRenderer renderer = renderer(widget);
        List<WidgetData> page = List.of(widgetData("{\"showCaption\":false,\"showPersons\":false}", 6, 4));
        byte[][] days = new byte[3][];
        // three photos: a cycle is three days starting at an epoch day divisible by 3
        long firstDay = java.time.LocalDate.of(2026, 12, 19).toEpochDay();
        firstDay -= Math.floorMod(firstDay, 3);
        Instant start = java.time.LocalDate.ofEpochDay(firstDay).atTime(12, 0).atZone(ZoneId.of("Europe/Berlin"))
                .toInstant();
        for (int i = 0; i < 3; i++) {
            Instant at = start.plusSeconds(86_400L * i);
            days[i] = GrayImages.toPng(renderer.renderPage(page, ctx(0, at, "kitchen", true), FooterSettings.OFF));
            byte[] again = GrayImages.toPng(renderer.renderPage(page, ctx(0, at.plusSeconds(3600), "kitchen", true),
                    FooterSettings.OFF));
            byte[] preview = GrayImages.toPng(renderer.renderPage(page, ctx(0, at.plusSeconds(7200), "kitchen"),
                    FooterSettings.OFF));
            assertThat(preview).as("a preview shows what the Kindle shows").isEqualTo(days[i]);
            assertThat(again).as("same day, same picture").isEqualTo(days[i]);
        }
        // three photos, one cycle: three different pictures
        assertThat(days[0]).isNotEqualTo(days[1]);
        assertThat(days[1]).isNotEqualTo(days[2]);
        assertThat(days[0]).isNotEqualTo(days[2]);
    }

    @Test
    void theWidgetSchemaOffersPhotosAndHasDefaultsForEverything() {
        var schema = PhotoWidget.schema(PhotoDemoData.photos(), List.of("Herbst", "Sommer"), List.of("familie"));
        var resolved = schema.resolve(null);
        assertThat(resolved.getString("mode")).isEqualTo("day");
        assertThat(resolved.getString("fit")).isEqualTo("fit");
        assertThat(resolved.getString("dither")).isEqualTo("floyd");
        assertThat(resolved.getString("contrast")).isEqualTo("medium");
        assertThat(schema.toJson().toString()).contains(PhotoDemoData.SUNSET, "Herbst", "familie");
        assertThat(schema.validate(Json.createObjectBuilder().add("dither", "atkinson").add("fit", "fit").build()))
                .isEmpty();
        assertThat(schema.validate(Json.createObjectBuilder().add("dither", "bogus").build())).isNotEmpty();
    }

    /** Records the photo of every stored step, per rotation key. */
    static final class RecordingMemory implements RotationMemory {
        final RotationMemory inner = RotationMemory.inMemory();
        final java.util.Map<String, List<String>> stored = new java.util.TreeMap<>();

        @Override
        public Optional<State> load(String key) {
            return inner.load(key);
        }

        @Override
        public void store(String key, State state) {
            stored.computeIfAbsent(key, k -> new java.util.ArrayList<>()).add(state.current());
            inner.store(key, state);
        }
    }

    @Test
    void twoRefreshWidgetsWithTheSameSelectionOnOnePageRotateIndependentlyWithoutSkipping() {
        RecordingMemory memory = new RecordingMemory();
        PhotoWidget widget = new PhotoWidget(library, conversions, new RefreshCounter(), memory);
        PageRenderer renderer = renderer(widget);
        String config = "{\"mode\":\"refresh\",\"showCaption\":false,\"showPersons\":false}";
        WidgetData first = new WidgetData("first", PhotoWidget.ID, 0, 0, 6, 4, config);
        // same selection, another size: before the fix both shared one rotation key with two different counters
        WidgetData second = new WidgetData("second", PhotoWidget.ID, 6, 0, 6, 6, config);
        int count = library.enabledPhotos().size();
        Instant at = NOON;
        // the second widget is added to the page after two fetches
        for (int fetch = 0; fetch < 2; fetch++) {
            renderer.renderPage(List.of(first), ctx(0, at, "kitchen", true), FooterSettings.OFF);
            at = at.plusSeconds(120);
        }
        for (int fetch = 0; fetch < 2 * count; fetch++) {
            renderer.renderPage(List.of(first, second), ctx(0, at, "kitchen", true), FooterSettings.OFF);
            at = at.plusSeconds(120);
        }
        assertThat(memory.stored).hasSize(2);
        List<String> ofFirst = memory.stored.entrySet().stream().filter(e -> e.getKey().contains("|first|"))
                .findFirst().orElseThrow().getValue();
        List<String> ofSecond = memory.stored.entrySet().stream().filter(e -> e.getKey().contains("|second|"))
                .findFirst().orElseThrow().getValue();
        // one step per fetch, every photo once per round, no photo skipped
        assertThat(ofFirst).hasSize(2 + 2 * count);
        assertThat(ofSecond).hasSize(2 * count);
        for (List<String> shown : List.of(ofFirst, ofSecond)) {
            for (int round = 0; round + count <= shown.size(); round += count) {
                assertThat(new java.util.HashSet<>(shown.subList(round, round + count))).as("round of %s", shown)
                        .hasSize(count);
            }
        }
    }

    @Test
    void theRendererTellsTheWidgetItsInstanceIdAndPreviewsLeaveTheRotationAlone() {
        RecordingMemory memory = new RecordingMemory();
        PhotoWidget widget = new PhotoWidget(library, conversions, new RefreshCounter(), memory);
        PageRenderer renderer = renderer(widget);
        List<WidgetData> page = List.of(new WidgetData("w-42", PhotoWidget.ID, 0, 0, 6, 4,
                "{\"mode\":\"refresh\",\"showCaption\":false}"));
        byte[] device = GrayImages.toPng(renderer.renderPage(page, ctx(0, NOON, "kitchen", true),
                FooterSettings.OFF));
        assertThat(memory.stored.keySet()).singleElement().asString().contains("kitchen|w-42|");
        for (int i = 1; i <= 5; i++) {
            // previews (also for other days) show the device's photo and store nothing
            byte[] preview = GrayImages.toPng(renderer.renderPage(page, ctx(0, NOON.plusSeconds(600L * i), "kitchen"),
                    FooterSettings.OFF));
            assertThat(preview).isEqualTo(device);
        }
        assertThat(memory.stored.values()).singleElement().asList().hasSize(1);
    }
}
