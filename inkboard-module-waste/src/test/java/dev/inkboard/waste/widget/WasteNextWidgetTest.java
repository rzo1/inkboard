package dev.inkboard.waste.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.DataReport;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.waste.demo.InMemoryWasteSource;
import dev.inkboard.waste.demo.WasteDemoData;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code waste.next} on the demo data: structure, highlight, empty and error states, determinism. */
class WasteNextWidgetTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** Monday 21.12.2026, 18:00 in Berlin: the evening before the demo's yellow bag (Tuesday). */
    private static final Instant EVENING = Instant.parse("2026-12-21T17:00:00Z");
    /** Monday 21.12.2026, 10:00 in Berlin. */
    private static final Instant MORNING = Instant.parse("2026-12-21T09:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 21);
    private static final Rectangle BOUNDS = new Rectangle(20, 20, 520, 360);

    private static WasteNextWidget widget(WasteData data) {
        return new WasteNextWidget(new InMemoryWasteSource(data));
    }

    private static WasteNextWidget demo() {
        return widget(WasteDemoData.data(TODAY, Instant.parse("2026-12-21T05:00:00Z")));
    }

    static RenderContext ctx(Instant at, Locale locale) {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, locale, BERLIN, null, null))
                .clock(Clock.fixed(at, ZoneOffset.UTC)).build();
    }

    static JsonObject config(WasteNextWidget widget, String json) {
        return widget.configSchema().resolve(Json.createReader(new StringReader(json)).readObject());
    }

    static BufferedImage render(WasteNextWidget widget, String config, Rectangle bounds, RenderContext ctx) {
        BufferedImage image = new BufferedImage(bounds.x + bounds.width + 20, bounds.y + bounds.height + 20,
                BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        widget.render(g, bounds, config(widget, config), ctx);
        g.dispose();
        return image;
    }

    static int dark(BufferedImage image, Rectangle area) {
        int count = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                if (image.getRaster().getSample(x, y, 0) < 60) {
                    count++;
                }
            }
        }
        return count;
    }

    /** Pixels that are not white. */
    static int gray(BufferedImage image, Rectangle area) {
        int count = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                if (image.getRaster().getSample(x, y, 0) < 200) {
                    count++;
                }
            }
        }
        return count;
    }

    static boolean outsideIsWhite(BufferedImage image, Rectangle bounds) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (!bounds.contains(x, y) && image.getRaster().getSample(x, y, 0) != 255) {
                    return false;
                }
            }
        }
        return true;
    }

    @Test
    void schemaDefaultsAreValid() {
        WasteNextWidget widget = demo();
        assertThat(widget.id()).isEqualTo("waste.next");
        assertThat(widget.configSchema().validate(widget.configSchema().defaults())).isEmpty();
        assertThat(widget.configSchema().validate(Json.createObjectBuilder().add("maxItems", 0).build()))
                .isNotEmpty();
        assertThat(widget.configSchema().validate(Json.createObjectBuilder().add("eveningFrom", "25:00").build()))
                .isNotEmpty();
        assertThat(widget.name().get(Locale.GERMAN)).isEqualTo("Müllabfuhr");
        assertThat(widget.name().get(Locale.ENGLISH)).isEqualTo("Waste collection");
    }

    @Test
    void theEveningBeforeAPickupShowsABlackBannerAtTheTop() {
        BufferedImage evening = render(demo(), "{}", BOUNDS, ctx(EVENING, Locale.GERMAN));
        BufferedImage morning = render(demo(), "{}", BOUNDS, ctx(MORNING, Locale.GERMAN));
        // below the heading: the banner is a solid black band
        Rectangle band = new Rectangle(BOUNDS.x + BOUNDS.width - 60, BOUNDS.y + 70, 40, 40);
        assertThat(dark(evening, band)).isGreaterThan(band.width * band.height * 8 / 10);
        assertThat(dark(morning, band)).isLessThan(band.width * band.height / 2);
        assertThat(outsideIsWhite(evening, BOUNDS)).isTrue();
        assertThat(outsideIsWhite(morning, BOUNDS)).isTrue();
    }

    @Test
    void theHighlightCanBeSwitchedOff() {
        BufferedImage off = render(demo(), "{\"highlight\":false}", BOUNDS, ctx(EVENING, Locale.GERMAN));
        Rectangle band = new Rectangle(BOUNDS.x + BOUNDS.width - 60, BOUNDS.y + 70, 40, 40);
        assertThat(dark(off, band)).isLessThan(band.width * band.height / 2);
    }

    @Test
    void theViewGroupsDaysAndLabelsThemRelatively() {
        WasteData data = WasteDemoData.data(TODAY, Instant.parse("2026-12-21T05:00:00Z"));
        List<UpcomingPickups.Day> days = UpcomingPickups.days(data, TODAY, TODAY.plusDays(20), Set.of(),
                Locale.GERMAN);
        assertThat(days).isSortedAccordingTo((a, b) -> a.date().compareTo(b.date()));
        UpcomingPickups.Day tomorrow = days.stream().filter(day -> day.date().equals(TODAY.plusDays(1))).findFirst()
                .orElseThrow();
        assertThat(tomorrow.labels()).contains("Gelber Sack");
        assertThat(WasteMessages.relativeDay(TODAY, TODAY, Locale.GERMAN)).isEqualTo("Heute");
        assertThat(WasteMessages.relativeDay(TODAY.plusDays(1), TODAY, Locale.GERMAN)).isEqualTo("Morgen");
        assertThat(WasteMessages.relativeDay(TODAY.plusDays(1), TODAY, Locale.ENGLISH)).isEqualTo("Tomorrow");
        assertThat(WasteMessages.relativeDay(LocalDate.of(2026, 12, 28), TODAY, Locale.GERMAN))
                .isEqualTo("Mo 28.12.");
        assertThat(WasteMessages.relativeDay(LocalDate.of(2026, 12, 28), TODAY, Locale.ENGLISH))
                .isEqualTo("Mon 28 Dec");
        // the manual bulky pickup and the unknown summary ("Other" with the raw text) are in the list
        assertThat(days).flatExtracting(UpcomingPickups.Day::items).extracting(UpcomingPickups.Item::label)
                .contains("Sperrmüll", "Schadstoffe");
    }

    @Test
    void hiddenTypesAndCustomLabelsAreApplied() {
        WasteData base = WasteDemoData.data(TODAY, Instant.parse("2026-12-21T05:00:00Z"));
        WasteData custom = new WasteData(base.subscriptions(), base.pickups(), base.manual(), true, base.rules(),
                WasteDemoData.customTypes());
        List<UpcomingPickups.Day> days = UpcomingPickups.days(custom, TODAY, TODAY.plusDays(60), Set.of(),
                Locale.GERMAN);
        assertThat(days).flatExtracting(UpcomingPickups.Day::items).extracting(UpcomingPickups.Item::type)
                .doesNotContain(dev.inkboard.waste.type.WasteType.GLASS);
        assertThat(days).flatExtracting(UpcomingPickups.Day::items).extracting(UpcomingPickups.Item::label)
                .contains("Gelbe Tonne").doesNotContain("Gelber Sack");
        // a type filter
        assertThat(UpcomingPickups.days(base, TODAY, TODAY.plusDays(60),
                Set.of(dev.inkboard.waste.type.WasteType.PAPER), Locale.GERMAN))
                .flatExtracting(UpcomingPickups.Day::items).extracting(UpcomingPickups.Item::type)
                .containsOnly(dev.inkboard.waste.type.WasteType.PAPER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"style\":\"compact\"}", "{\"showHeading\":false,\"maxItems\":2}",
            "{\"types\":[\"paper\"]}", "{\"daysAhead\":1}"})
    void rendersInsideItsBoundsWithFewGraysAndDeterministically(String config) {
        for (Rectangle bounds : List.of(BOUNDS, new Rectangle(10, 10, 260, 60), new Rectangle(10, 10, 1000, 140),
                new Rectangle(5, 5, 160, 400))) {
            for (Instant at : List.of(EVENING, MORNING)) {
                BufferedImage first = render(demo(), config, bounds, ctx(at, Locale.GERMAN));
                BufferedImage second = render(demo(), config, bounds, ctx(at, Locale.GERMAN));
                assertThat(outsideIsWhite(first, bounds)).as(config + " " + bounds).isTrue();
                assertThat(Arrays.equals(pixels(first), pixels(second))).as("deterministic").isTrue();
                assertThat(gray(first, bounds)).as("draws something " + config + " " + bounds + " " + at).isPositive();
            }
        }
    }

    @Test
    void compactShowsTheBannerAsOneBlackLine() {
        Rectangle line = new Rectangle(10, 10, 700, 70);
        BufferedImage evening = render(demo(), "{\"style\":\"compact\"}", line, ctx(EVENING, Locale.GERMAN));
        BufferedImage morning = render(demo(), "{\"style\":\"compact\"}", line, ctx(MORNING, Locale.GERMAN));
        assertThat(dark(evening, line)).isGreaterThan(line.width * line.height / 2);
        assertThat(dark(morning, line)).isLessThan(line.width * line.height / 3);
    }

    @Test
    void theDataAgeIsReportedForTheStaleMarker() {
        RenderContext ctx = ctx(EVENING, Locale.GERMAN);
        render(demo(), "{}", BOUNDS, ctx);
        assertThat(ctx.dataReports()).extracting(DataReport::sourceId).containsExactly("waste");
        assertThat(ctx.staleData()).isEmpty();
        // three days later without a successful fetch: stale
        RenderContext later = ctx(EVENING.plusSeconds(3 * 86_400), Locale.GERMAN);
        render(demo(), "{}", BOUNDS, later);
        assertThat(later.staleData()).extracting(DataReport::sourceId).containsExactly("waste");
    }

    @Test
    void emptyNoSourceLoadingAndErrorStatesDifferFromEachOther() {
        Instant now = EVENING;
        BufferedImage empty = render(widget(WasteDemoData.empty(now)), "{}", BOUNDS, ctx(now, Locale.GERMAN));
        BufferedImage none = render(widget(new WasteData(List.of(), List.of(), List.of(), false,
                dev.inkboard.waste.type.WasteRule.DEFAULTS, java.util.Map.of())), "{}", BOUNDS,
                ctx(now, Locale.GERMAN));
        BufferedImage unreachable = render(widget(WasteDemoData.unreachable(now)), "{}", BOUNDS,
                ctx(now, Locale.GERMAN));
        WasteNextWidget broken = new WasteNextWidget((from, to) -> {
            throw new IllegalStateException("database down");
        });
        BufferedImage error = render(broken, "{}", BOUNDS, ctx(now, Locale.GERMAN));
        Set<Integer> hashes = new HashSet<>();
        for (BufferedImage image : List.of(empty, none, unreachable, error)) {
            assertThat(outsideIsWhite(image, BOUNDS)).isTrue();
            assertThat(gray(image, BOUNDS)).isPositive();
            hashes.add(Arrays.hashCode(pixels(image)));
        }
        assertThat(hashes).hasSize(4);
    }

    @Test
    void aFailingSourceWithDataStillShowsTheListPlusAWarningLine() {
        WasteNextWidget failing = widget(WasteDemoData.data(TODAY, Instant.parse("2026-12-20T05:00:00Z"), true));
        BufferedImage image = render(failing, "{\"highlight\":false}", BOUNDS, ctx(MORNING, Locale.GERMAN));
        BufferedImage healthy = render(demo(), "{\"highlight\":false}", BOUNDS, ctx(MORNING, Locale.GERMAN));
        Rectangle bottomLine = new Rectangle(BOUNDS.x, BOUNDS.y + BOUNDS.height - 30, BOUNDS.width, 30);
        assertThat(dark(image, bottomLine)).isGreaterThan(dark(healthy, bottomLine));
    }

    @Test
    void englishRendersToo() {
        BufferedImage image = render(demo(), "{}", BOUNDS, ctx(EVENING, Locale.ENGLISH));
        assertThat(dark(image, BOUNDS)).isPositive();
        assertThat(WasteMessages.get(Locale.ENGLISH, "highlight.evening")).isEqualTo("Put out tonight");
    }

    private static byte[] pixels(BufferedImage image) {
        return ((java.awt.image.DataBufferByte) image.getRaster().getDataBuffer()).getData();
    }
}
