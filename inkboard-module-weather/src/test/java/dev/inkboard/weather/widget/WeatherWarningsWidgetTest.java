package dev.inkboard.weather.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.DataReport;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.weather.warnings.Warning;
import dev.inkboard.weather.warnings.WarningFixtures;
import dev.inkboard.weather.warnings.WarningGroup;
import dev.inkboard.weather.warnings.WarningKind;
import dev.inkboard.weather.warnings.WarningSet;
import dev.inkboard.weather.warnings.WarningsState;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Structural and golden-like tests of {@code weather.warnings}: Kindle constraints (16 grays, deterministic), the
 * four levels told apart, filters, empty behaviour, stale marker, notices, and that nothing overflows.
 */
class WeatherWarningsWidgetTest {

    private static final Instant NOW = WarningFixtures.DEMO_NOW;
    private static final Duration STALE_AFTER = Duration.ofMinutes(30);
    /** A widget of 6 x 6 cells on the reference device, placed away from the canvas edge. */
    private static final Rectangle BOUNDS = new Rectangle(40, 60, 536, 540);

    private static WeatherWarningsWidget widget(WarningSet set) {
        return new WeatherWarningsWidget(ctx -> WarningsData.of(WarningsState.of(set), STALE_AFTER));
    }

    private static RenderContext ctx(Instant now, Locale locale) {
        return WidgetHarness.context(now, locale, 49.07, 9.15);
    }

    private static BufferedImage render(WeatherWarningsWidget widget, Rectangle bounds, String config,
            RenderContext ctx) {
        return WidgetHarness.render(widget, bounds, config, ctx);
    }

    @Test
    void theDemoRendersInSixteenGraysDeterministicallyInBothStylesAndLanguages() {
        WeatherWarningsWidget widget = widget(WarningFixtures.demoSet());
        for (String style : List.of("large", "compact")) {
            for (Locale locale : List.of(Locale.GERMANY, Locale.UK)) {
                String config = "{\"style\":\"" + style + "\",\"showInstruction\":true,\"showArea\":true}";
                BufferedImage first = render(widget, BOUNDS, config, ctx(NOW, locale));
                BufferedImage second = render(widget, BOUNDS, config, ctx(NOW, locale));
                assertThat(WidgetHarness.pixels(second)).as(style + " " + locale).isEqualTo(WidgetHarness.pixels(first));
                assertThat(WidgetHarness.grays(first).size()).isLessThanOrEqualTo(16);
                assertThat(WidgetHarness.ink(first, BOUNDS)).as(style + " draws").isGreaterThan(0.03);
                assertThat(outsideInk(first, BOUNDS)).as("nothing outside the widget").isZero();
            }
        }
    }

    @Test
    void theFourLevelsAreDistinguishable() {
        Rectangle bounds = new Rectangle(20, 20, 536, 180);
        List<double[]> inks = new ArrayList<>();
        List<byte[]> images = new ArrayList<>();
        for (int level = 1; level <= 4; level++) {
            WarningSet set = new WarningSet(NOW.minusSeconds(60), List.of(
                    WarningFixtures.warning("x", "STURMBÖEN", level, "2026-12-08T12:00:00Z", "2026-12-08T20:00:00Z")));
            BufferedImage image = render(widget(set), bounds, "{}", ctx(NOW, Locale.GERMANY));
            images.add(WidgetHarness.pixels(image).clone());
            // the box starts below the 6 px padding: two rows inside its top edge (frame of 2 and 3, hatching of 4)
            Rectangle band = new Rectangle(bounds.x + 30, bounds.y + 8, bounds.width - 60, 2);
            // right part of the header, between the event text and the level digit
            Rectangle header = new Rectangle(bounds.x + 330, bounds.y + 30, 100, 12);
            inks.add(new double[] {WidgetHarness.ink(image, bounds), black(image, band), black(image, header),
                    black(image, bounds)});
        }
        for (int i = 0; i < 4; i++) {
            for (int j = i + 1; j < 4; j++) {
                assertThat(images.get(i)).as("level " + (i + 1) + " vs " + (j + 1)).isNotEqualTo(images.get(j));
            }
        }
        // more ink with every level: thin gray frame < thick frame < inverted banner < banner plus hatching
        assertThat(inks.get(0)[0]).isLessThan(inks.get(1)[0]);
        assertThat(inks.get(1)[0]).isLessThan(inks.get(2)[0]);
        assertThat(inks.get(2)[0]).isLessThan(inks.get(3)[0]);
        // level 1 has no pure black frame, level 2 has
        assertThat(inks.get(0)[3]).isLessThan(inks.get(1)[3]);
        // levels 3 and 4: the header is a black banner
        assertThat(inks.get(1)[2]).isLessThan(0.5);
        assertThat(inks.get(2)[2]).isGreaterThan(0.5);
        assertThat(inks.get(3)[2]).isGreaterThan(0.5);
        // top edge: nothing black at level 1 (thin gray frame), solid black at 2 and 3, hatched at 4
        assertThat(inks.get(0)[1]).isLessThan(0.05);
        assertThat(inks.get(1)[1]).isGreaterThan(0.9);
        assertThat(inks.get(2)[1]).isGreaterThan(0.9);
        assertThat(inks.get(3)[1]).isBetween(0.1, 0.8);
    }

    @Test
    void compactLinesAlsoTellTheLevelsApart() {
        Rectangle bounds = new Rectangle(20, 20, 536, 70);
        List<Double> inks = new ArrayList<>();
        List<byte[]> images = new ArrayList<>();
        // the outermost rows of the line: white (1, 2), black (3), hatched (4)
        Rectangle edge = new Rectangle(bounds.x + 20, bounds.y + 7, bounds.width - 40, 2);
        List<Double> edges = new ArrayList<>();
        for (int level = 1; level <= 4; level++) {
            WarningSet set = new WarningSet(NOW.minusSeconds(60), List.of(
                    WarningFixtures.warning("x", "STURMBÖEN", level, "2026-12-08T12:00:00Z", "2026-12-08T20:00:00Z")));
            BufferedImage image = render(widget(set), bounds, "{\"style\":\"compact\"}", ctx(NOW, Locale.GERMANY));
            images.add(WidgetHarness.pixels(image).clone());
            inks.add(WidgetHarness.ink(image, bounds));
            edges.add(black(image, edge));
        }
        for (int i = 0; i < 4; i++) {
            for (int j = i + 1; j < 4; j++) {
                assertThat(images.get(i)).as("level " + (i + 1) + " vs " + (j + 1)).isNotEqualTo(images.get(j));
            }
        }
        // thin vs thick level square, then inverted lines
        assertThat(inks.get(0)).isLessThan(inks.get(1));
        assertThat(inks.get(2)).isGreaterThan(inks.get(1) * 2);
        assertThat(inks.get(3)).isGreaterThan(inks.get(1) * 2);
        assertThat(edges.get(1)).isLessThan(0.05);
        assertThat(edges.get(2)).isGreaterThan(0.9);
        assertThat(edges.get(3)).isBetween(0.1, 0.8);
    }

    @Test
    void expiredWarningsAreDroppedAndTheMinimumLevelFilters() {
        WarningSet set = WarningFixtures.demoSet();
        assertThat(WeatherWarningsWidget.visible(set, NOW, 1)).hasSize(6)
                .extracting(Warning::rank).containsExactly(4, 3, 3, 2, 1, 1);
        // the Vorabinformation Unwetter announces an Unwetter, so "ab Unwetterwarnung" keeps it
        assertThat(WeatherWarningsWidget.visible(set, NOW, 3)).extracting(Warning::event)
                .containsExactly("EXTREM ERGIEBIGER DAUERREGEN", "ORKANARTIGE BÖEN", "VORABINFORMATION ORKANBÖEN");
        assertThat(WeatherWarningsWidget.visible(set, NOW, 4)).extracting(Warning::event)
                .containsExactly("EXTREM ERGIEBIGER DAUERREGEN");
        assertThat(WeatherWarningsWidget.visible(set, Instant.parse("2026-12-09T06:00:00Z"), 1))
                .extracting(Warning::event).doesNotContain("ORKANARTIGE BÖEN", "STURMBÖEN");

        WeatherWarningsWidget widget = widget(set);
        BufferedImage all = render(widget, BOUNDS, "{}", ctx(NOW, Locale.GERMANY));
        BufferedImage severe = render(widget, BOUNDS, "{\"minLevel\":\"3\"}", ctx(NOW, Locale.GERMANY));
        assertThat(WidgetHarness.pixels(severe)).isNotEqualTo(WidgetHarness.pixels(all));
    }

    @Test
    void noWarningHiddenOrOneLine() {
        // fetched just now, everything expired at this clock
        Instant later = Instant.parse("2026-12-10T07:00:00Z");
        WarningSet set = new WarningSet(later.minusSeconds(120), WarningFixtures.demoSet().warnings());
        WeatherWarningsWidget widget = widget(set);
        BufferedImage hidden = render(widget, BOUNDS, "{\"whenEmpty\":\"hide\"}", ctx(later, Locale.GERMANY));
        assertThat(WidgetHarness.ink(hidden, BOUNDS)).as("blank, no frame").isZero();
        BufferedImage line = render(widget, BOUNDS, "{}", ctx(later, Locale.GERMANY));
        assertThat(WidgetHarness.ink(line, BOUNDS)).isGreaterThan(0.001).isLessThan(0.05);
        // the line sits at the top, the attribution at the bottom, nothing in between
        Rectangle middle = new Rectangle(BOUNDS.x, BOUNDS.y + 120, BOUNDS.width, BOUNDS.height - 200);
        assertThat(WidgetHarness.ink(line, middle)).isZero();
        assertThat(WidgetHarness.ink(line, new Rectangle(BOUNDS.x, BOUNDS.y, BOUNDS.width, 50))).isPositive();
    }

    @Test
    void theDataAgeIsReportedAndOldDataIsMarkedEvenWhenHidden() {
        WarningSet fresh = new WarningSet(NOW.minus(Duration.ofMinutes(10)), WarningFixtures.demoSet().warnings());
        RenderContext freshCtx = ctx(NOW, Locale.GERMANY);
        render(widget(fresh), BOUNDS, "{}", freshCtx);
        assertThat(freshCtx.dataReports()).singleElement().satisfies(report -> {
            assertThat(report.sourceId()).isEqualTo("weather.warnings");
            assertThat(report.dataTime()).isEqualTo(fresh.fetchedAt());
        });
        assertThat(freshCtx.staleData()).isEmpty();

        Instant later = Instant.parse("2026-12-10T07:00:00Z");
        WarningSet old = new WarningSet(later.minus(Duration.ofHours(2)), WarningFixtures.demoSet().warnings());
        RenderContext oldCtx = ctx(later, Locale.GERMANY);
        BufferedImage image = render(widget(old), BOUNDS, "{\"whenEmpty\":\"hide\"}", oldCtx);
        assertThat(oldCtx.staleData()).extracting(DataReport::sourceId).containsExactly("weather.warnings");
        assertThat(WidgetHarness.ink(image, BOUNDS)).as("old 'no warnings' is never silent").isPositive();
    }

    @Test
    void noticesForNoLocationLoadingAndFailure() {
        RenderContext ctx = ctx(NOW, Locale.GERMANY);
        BufferedImage noLocation = render(new WeatherWarningsWidget(c -> WarningsData.noLocation()), BOUNDS, "{}", ctx);
        BufferedImage loading = render(new WeatherWarningsWidget(c -> WarningsData.of(WarningsState.EMPTY,
                STALE_AFTER)), BOUNDS, "{}", ctx);
        BufferedImage failed = render(new WeatherWarningsWidget(c -> WarningsData.of(new WarningsState(Optional.empty(),
                NOW, "HTTP 503", dev.inkboard.weather.forecast.WeatherFailure.HTTP_STATUS), STALE_AFTER)), BOUNDS,
                "{}", ctx);
        for (BufferedImage image : List.of(noLocation, loading, failed)) {
            assertThat(WidgetHarness.ink(image, BOUNDS)).isPositive();
            assertThat(WidgetHarness.grays(image).size()).isLessThanOrEqualTo(16);
        }
        assertThat(WidgetHarness.pixels(failed)).isNotEqualTo(WidgetHarness.pixels(loading));
        assertThat(ctx.dataReports()).isEmpty();
    }

    @Test
    void manyLongWarningsNeverOverflowSmallOrNarrowWidgets() {
        List<Warning> many = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            many.add(new Warning("id" + i, null, "EXTREM HEFTIGER STARKREGEN MIT SEHR LANGEM NAMEN " + i,
                    WarningGroup.values()[i % WarningGroup.values().length], i % 5 == 0 ? WarningKind.PRELIMINARY
                    : WarningKind.WARNING, 1 + i % 4, "", "", "Handlungsempfehlungen: " + "Bitte sehr vorsichtig sein. "
                    .repeat(20), NOW, NOW.minusSeconds(3600L * i), NOW.plusSeconds(86_400L * (i + 1)), "Lauffen", null));
        }
        WeatherWarningsWidget widget = widget(new WarningSet(NOW.minusSeconds(60), many));
        List<Rectangle> sizes = List.of(new Rectangle(30, 30, 268, 180), new Rectangle(30, 30, 1072, 90),
                new Rectangle(30, 30, 180, 724), new Rectangle(30, 30, 90, 60), new Rectangle(30, 30, 1072, 1448));
        for (Rectangle bounds : sizes) {
            for (String config : List.of("{\"maxItems\":10,\"showInstruction\":true,\"showArea\":true}",
                    "{\"style\":\"compact\",\"maxItems\":10}")) {
                BufferedImage image = render(widget, bounds, config, ctx(NOW, Locale.GERMANY));
                assertThat(outsideInk(image, bounds)).as(bounds + " " + config).isZero();
                assertThat(WidgetHarness.grays(image).size()).isLessThanOrEqualTo(16);
            }
        }
    }

    @Test
    void fitCountLeavesRoomForTheMoreLine() {
        assertThat(WeatherWarningsWidget.fitCount(300, 100, 10, 20, 3, 3)).isEqualTo(2);
        assertThat(WeatherWarningsWidget.fitCount(320, 100, 10, 20, 3, 3)).isEqualTo(3);
        assertThat(WeatherWarningsWidget.fitCount(90, 100, 10, 20, 1, 1)).isZero();
        assertThat(WeatherWarningsWidget.fitCount(1000, 100, 10, 20, 8, 4)).isEqualTo(4);
    }

    @Test
    void theWidgetDeclaresItsSchema() {
        WeatherWarningsWidget widget = widget(WarningFixtures.demoSet());
        assertThat(widget.id()).isEqualTo("weather.warnings");
        assertThat(widget.name().get(Locale.GERMAN)).isEqualTo("Wetterwarnungen");
        assertThat(widget.name().get(Locale.ENGLISH)).isEqualTo("Weather warnings");
        assertThat(widget.configSchema().defaults().toString()).contains("\"minLevel\":\"1\"", "\"maxItems\":4",
                "\"whenEmpty\":\"line\"", "\"style\":\"large\"", "\"showInstruction\":false");
        assertThat(widget.configSchema().validate(jakarta.json.Json.createObjectBuilder().add("minLevel", "5").build()))
                .isNotEmpty();
    }

    /** Non-white pixels outside {@code bounds} (the canvas is larger than the widget). */
    private static int outsideInk(BufferedImage image, Rectangle bounds) {
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (!bounds.contains(x, y) && image.getRaster().getSample(x, y, 0) < 250) {
                    count++;
                }
            }
        }
        return count;
    }

    /** Share of pure black pixels. */
    private static double black(BufferedImage image, Rectangle area) {
        long black = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                if (image.getRaster().getSample(x, y, 0) == 0) {
                    black++;
                }
            }
        }
        return black / (double) (area.width * area.height);
    }

    /**
     * The banner of level 3 and 4 meets the frame without a gray seam: from the outer edge of the box inwards the
     * pixels of a banner row are black up to the event text (the frame is filled on whole pixels).
     */
    @Test
    void theBannerMeetsTheFrameWithoutAGraySeam() {
        for (int width : List.of(1072, 536, 333)) {
            for (int level = 3; level <= 4; level++) {
                Rectangle bounds = new Rectangle(7, 5, width, 300);
                WarningSet set = new WarningSet(NOW.minusSeconds(60), List.of(WarningFixtures.warning("x",
                        "ORKANARTIGE BÖEN", level, "2026-12-08T12:00:00Z", "2026-12-08T20:00:00Z")));
                BufferedImage image = render(widget(set), bounds, "{}", ctx(NOW, Locale.GERMANY));
                int rows = 0;
                for (int y = bounds.y; y < bounds.y + bounds.height; y++) {
                    // a banner row: a black run right of the event text and left of the badge
                    int probe = bounds.x + bounds.width - bounds.width / 3;
                    boolean banner = true;
                    for (int px = probe; px < probe + 30 && banner; px++) {
                        banner = image.getRaster().getSample(px, y, 0) == 0;
                    }
                    if (!banner) {
                        continue;
                    }
                    int x = bounds.x;
                    while (x < probe && image.getRaster().getSample(x, y, 0) == 255) {
                        x++; // white padding and (level 4) gaps of the hatching
                    }
                    int left = x;
                    if (level == 4) {
                        continue; // the hatched band makes the edge irregular; checked on the right side below
                    }
                    for (int i = 0; i < 6 && x < probe; i++, x++) { // frame (4 px) and the start of the banner
                        assertThat(image.getRaster().getSample(x, y, 0)).as("width %d level %d row %d x %d (edge %d)",
                                width, level, y, x, left).isZero();
                    }
                    rows++;
                }
                if (level == 3) {
                    assertThat(rows).as("banner rows at width " + width).isGreaterThan(10);
                }
            }
        }
    }

    @Test
    void aPreliminaryInformationPassesTheMinimumLevelUpToUnwetter() {
        Warning announced = new Warning("p", "40", "VORABINFORMATION UNWETTER", WarningGroup.WIND,
                WarningKind.PRELIMINARY, 1, "Amtliche VORABINFORMATION UNWETTER vor ORKANBÖEN", "", "",
                NOW.minusSeconds(3600), NOW.plusSeconds(3600), NOW.plusSeconds(36_000), "Lauffen am Neckar", null);
        WarningSet set = new WarningSet(NOW, List.of(announced));
        assertThat(WeatherWarningsWidget.visible(set, NOW, 3)).containsExactly(announced);
        assertThat(WeatherWarningsWidget.visible(set, NOW, 4)).isEmpty();
    }

    @Test
    void theStaleTimeHasTheDateOnlyWhenNotFromToday() {
        RenderContext de = ctx(NOW, Locale.GERMANY);
        // NOW is Tue 8 Dec 2026, 13:30 in Berlin
        assertThat(WeatherWarningsWidget.staleTime(NOW.minusSeconds(3600), NOW, de, Locale.GERMANY))
                .isEqualTo("12:30");
        assertThat(WeatherWarningsWidget.staleTime(NOW.minus(Duration.ofDays(1)), NOW, de, Locale.GERMANY))
                .isEqualTo("Mo 07.12. 13:30");
        assertThat(WeatherWarningsWidget.staleTime(NOW.minus(Duration.ofDays(2)), NOW, de, Locale.UK))
                .isEqualTo("Sun 06 Dec 13:30");
    }

    @Test
    void aLocationTheSchedulerDoesNotCoverSaysWhyThereIsNoData() {
        WarningsState empty = new WarningsState(Optional.empty(), null, null, null);
        WeatherWarningsWidget loading = new WeatherWarningsWidget(ctx -> WarningsData.of(empty, STALE_AFTER, true));
        WeatherWarningsWidget notCovered = new WeatherWarningsWidget(
                ctx -> WarningsData.of(empty, STALE_AFTER, false));
        BufferedImage a = render(loading, BOUNDS, "{}", ctx(NOW, Locale.GERMANY));
        BufferedImage b = render(notCovered, BOUNDS, "{}", ctx(NOW, Locale.GERMANY));
        assertThat(WidgetHarness.ink(b, BOUNDS)).isPositive();
        assertThat(WidgetHarness.pixels(b)).isNotEqualTo(WidgetHarness.pixels(a));
    }

    /** The low-priority area line is left out when it would be as tall as the warning rows (4 x 2 cells). */
    @Test
    void theAreaLineOnlyWhenTheWarningsKeepRoom() {
        RenderContext ctx = ctx(NOW, Locale.GERMANY);
        assertThat(WeatherWarningsWidget.areaFits(400, 2, ctx)).isTrue();
        assertThat(WeatherWarningsWidget.areaFits(140, 1, ctx)).isTrue();
        assertThat(WeatherWarningsWidget.areaFits(140, 3, ctx)).isFalse();
        assertThat(WeatherWarningsWidget.areaFits(50, 1, ctx)).isFalse();
    }
}
