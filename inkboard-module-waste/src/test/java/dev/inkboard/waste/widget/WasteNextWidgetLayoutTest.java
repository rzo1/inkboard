package dev.inkboard.waste.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.waste.demo.InMemoryWasteSource;
import dev.inkboard.waste.demo.WasteDemoData;
import dev.inkboard.waste.widget.WasteNextWidget.Drawn;
import dev.inkboard.waste.widget.WasteNextWidget.Part;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Text layout of {@code waste.next} at the grid sizes the editor allows, on the reference device (1072 × 1448 with
 * the footer band: 12 × 16 cells), German and English, large and compact, for the evening banner, the morning
 * banner, a plain list, the empty state and a failing source: nothing is drawn outside its room, no text is cut
 * with "…" where a shorter whole form exists (only an own label without a shorter form may be cut, as the very last
 * resort), every day label is one of its whole forms, every list of names is the full or the short form, and the
 * banner always names every waste type it is about. The renders are written to {@code target/waste-layout/}.
 */
class WasteNextWidgetLayoutTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final int DEVICE_WIDTH = 1072;
    /** 1448 minus the footer band of max(24, round(0.025 × 1448)) = 36 px. */
    private static final int CONTENT_HEIGHT = 1412;
    private static final int ROWS = 16;
    /** The page renderer's gap around every widget (8 px each side). */
    private static final int WIDGET_GAP = 8;
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 21);
    private static final Instant FETCHED = Instant.parse("2026-12-21T05:00:00Z");

    /** The scenarios: clock, data and whether a banner must show. */
    enum Scenario {
        /** Monday 18:00: the evening before Tuesday's pickup. */
        EVENING(Instant.parse("2026-12-21T17:00:00Z"), true),
        /** Tuesday 07:00: the morning of the pickup. */
        MORNING_BANNER(Instant.parse("2026-12-22T06:00:00Z"), true),
        /** The evening banner with an own name for the yellow bag ("Gelbe Tonne": no shorter form). */
        OWN_LABEL(Instant.parse("2026-12-21T17:00:00Z"), true),
        /** Monday 10:00: the list only. */
        LIST(Instant.parse("2026-12-21T09:00:00Z"), false),
        /** No pickups in the window. */
        EMPTY(Instant.parse("2026-12-21T09:00:00Z"), false),
        /** The source failed after an earlier success: list plus warning line. */
        FAILING(Instant.parse("2026-12-21T09:00:00Z"), false),
        /** The source never answered: error box. */
        UNREACHABLE(Instant.parse("2026-12-21T09:00:00Z"), false);

        final Instant at;
        final boolean banner;

        Scenario(Instant at, boolean banner) {
            this.at = at;
            this.banner = banner;
        }

        WasteData data() {
            return switch (this) {
                case EMPTY -> WasteDemoData.empty(FETCHED);
                case FAILING -> WasteDemoData.data(TODAY, FETCHED, true);
                case UNREACHABLE -> WasteDemoData.unreachable(FETCHED);
                case OWN_LABEL -> {
                    WasteData base = WasteDemoData.data(TODAY, FETCHED);
                    yield new WasteData(base.subscriptions(), base.pickups(), base.manual(), true, base.rules(),
                            WasteDemoData.customTypes());
                }
                default -> WasteDemoData.data(TODAY, FETCHED);
            };
        }
    }

    static final int[][] SIZES = {{3, 1}, {3, 3}, {4, 3}, {6, 1}, {6, 3}, {12, 2}};

    static Stream<Arguments> cases() {
        Stream.Builder<Arguments> args = Stream.builder();
        for (Locale locale : List.of(Locale.GERMAN, Locale.ENGLISH)) {
            for (int[] size : SIZES) {
                for (String style : List.of("large", "compact")) {
                    for (Scenario scenario : Scenario.values()) {
                        args.add(Arguments.of(locale, size[0], size[1], style, scenario));
                    }
                }
            }
        }
        return args.build();
    }

    /** The widget's rectangle as the page renderer hands it over (top left cell, gaps removed). */
    static Rectangle bounds(int columns, int rows) {
        return new Rectangle(WIDGET_GAP, WIDGET_GAP, Math.floorDiv(columns * DEVICE_WIDTH, 12) - 2 * WIDGET_GAP,
                Math.floorDiv(rows * CONTENT_HEIGHT, ROWS) - 2 * WIDGET_GAP);
    }

    static RenderContext ctx(Instant at, Locale locale) {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, locale, BERLIN, null, null))
                .clock(Clock.fixed(at, ZoneOffset.UTC)).build();
    }

    record Result(BufferedImage image, List<Drawn> drawn) {
    }

    static Result render(Scenario scenario, Locale locale, Rectangle bounds, String style) {
        WasteNextWidget widget = new WasteNextWidget(new InMemoryWasteSource(scenario.data()));
        JsonObject config = widget.configSchema().resolve(Json.createReader(new StringReader(
                "{\"style\":\"" + style + "\"}")).readObject());
        BufferedImage image = new BufferedImage(bounds.x + bounds.width + WIDGET_GAP,
                bounds.y + bounds.height + WIDGET_GAP, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        List<Drawn> drawn = widget.draw(g, bounds, config, ctx(scenario.at, locale));
        g.dispose();
        return new Result(image, drawn);
    }

    private static Set<String> allDayForms(Locale locale, LocalDate today) {
        Set<String> forms = new HashSet<>();
        for (int i = 0; i < 400; i++) {
            forms.addAll(WasteMessages.dayForms(today.plusDays(i), today, locale));
        }
        return forms;
    }

    private static String joined(List<UpcomingPickups.Item> items, boolean shortForm) {
        return items.stream().map(item -> shortForm ? item.shortLabel() : item.label())
                .collect(Collectors.joining(", "));
    }

    @ParameterizedTest(name = "{0} {1}x{2} {3} {4}")
    @MethodSource("cases")
    void wholeFormsOnlyAndTheBannerNamesEveryType(Locale locale, int columns, int rows, String style,
            Scenario scenario) throws IOException {
        Rectangle bounds = bounds(columns, rows);
        Result result = render(scenario, locale, bounds, style);
        save(result.image(), locale, columns, rows, style, scenario);
        assertThat(WasteNextWidgetTest.outsideIsWhite(result.image(), bounds)).as("pixels outside").isTrue();
        List<Drawn> drawn = result.drawn();
        assertThat(drawn).as("draws text").isNotEmpty();
        LocalDate today = scenario.at.atZone(BERLIN).toLocalDate();
        Set<String> dayForms = allDayForms(locale, today);
        for (Drawn text : drawn) {
            if (text.part() == Part.NOTICE) {
                continue;
            }
            String what = text.part() + " '" + text.text() + "'";
            assertThat(text.x()).as(what).isGreaterThanOrEqualTo(bounds.x).isGreaterThanOrEqualTo(text.left());
            assertThat(text.x() + text.width()).as(what).isLessThanOrEqualTo(bounds.x + bounds.width)
                    .isLessThanOrEqualTo(text.left() + text.room());
            boolean ownLabel = text.types().stream().anyMatch(item -> !item.hasShortForm());
            if (!ownLabel) {
                assertThat(text.text()).as(what + " cut").doesNotContain("…");
            }
            if (text.part() == Part.DAY) {
                String label = text.text().endsWith(":") ? text.text().substring(0, text.text().length() - 1)
                        : text.text();
                assertThat(dayForms).as(what).contains(label);
            }
            if (text.part() == Part.TYPES && !text.text().contains("…")) {
                assertThat(text.text()).as(what).isIn(joined(text.types(), false), joined(text.types(), true));
            }
        }
        List<Drawn> bannerTypes = drawn.stream().filter(text -> text.part() == Part.BANNER_TYPES).toList();
        if (scenario.banner) {
            assertThat(bannerTypes).as("banner names").isNotEmpty();
            String names = bannerTypes.stream().map(Drawn::text).collect(Collectors.joining(" "));
            for (UpcomingPickups.Item item : bannerTypes.getFirst().types()) {
                assertThat(names).as("banner names %s", item.label()).containsAnyOf(item.label(), item.shortLabel());
            }
            assertThat(names).isIn(joined(bannerTypes.getFirst().types(), false),
                    joined(bannerTypes.getFirst().types(), true));
            // the phrase is there whenever the names leave room for it
            if (columns >= 4 || rows >= 3) {
                assertThat(drawn).as("phrase").anyMatch(text -> text.part() == Part.PHRASE);
            }
        } else {
            assertThat(bannerTypes).isEmpty();
        }
        if (scenario == Scenario.EMPTY) {
            String text = drawn.stream().filter(d -> d.part() == Part.EMPTY).map(Drawn::text)
                    .collect(Collectors.joining(" "));
            assertThat(text).as("empty text whole").isIn(WasteNextWidget.emptyForms(new WasteNextWidget.View(
                    List.of(), Optional.empty(), today, WasteNextWidget.DEFAULT_DAYS_AHEAD, false, null), locale));
        }
        if (scenario == Scenario.LIST || scenario == Scenario.FAILING) {
            assertThat(drawn).as("next day shown").anyMatch(text -> text.part() == Part.DAY);
            assertThat(drawn).as("its names shown").anyMatch(text -> text.part() == Part.TYPES);
        }
        if (scenario == Scenario.UNREACHABLE) {
            assertThat(drawn).extracting(Drawn::part).containsOnly(Part.NOTICE);
        }
    }

    @Test
    void theDefaultSizeShowsTheFullNamesAndTheEmptyTextWrapped() {
        Rectangle bounds = bounds(6, 3);
        Result list = render(Scenario.LIST, Locale.GERMAN, bounds, "large");
        assertThat(list.drawn()).filteredOn(text -> text.part() == Part.DAY).extracting(Drawn::text)
                .contains("Morgen", "Fr 25.12.");
        Result empty = render(Scenario.EMPTY, Locale.GERMAN, bounds, "large");
        assertThat(empty.drawn()).filteredOn(text -> text.part() == Part.EMPTY).extracting(Drawn::text)
                .hasSizeGreaterThan(1)
                .allSatisfy(line -> assertThat(line).doesNotContain("…"));
        assertThat(empty.drawn().stream().filter(text -> text.part() == Part.EMPTY).map(Drawn::text)
                .collect(Collectors.joining(" "))).isEqualTo("Keine Abholung in den nächsten 21 Tagen");
    }

    @Test
    void theOneRowBannerKeepsTheWasteTypes() {
        for (Locale locale : List.of(Locale.GERMAN, Locale.ENGLISH)) {
            for (int columns : new int[] {3, 4, 6}) {
                Result result = render(Scenario.EVENING, locale, bounds(columns, 1), "compact");
                String names = result.drawn().stream().filter(text -> text.part() == Part.BANNER_TYPES)
                        .map(Drawn::text).collect(Collectors.joining(" "));
                assertThat(names).as("%s %d columns", locale, columns).isNotBlank().doesNotContain("…");
            }
        }
        // six columns: phrase and names both whole
        Result de = render(Scenario.EVENING, Locale.GERMAN, bounds(6, 1), "compact");
        assertThat(de.drawn()).extracting(Drawn::part).contains(Part.PHRASE, Part.BANNER_TYPES);
    }

    @Test
    void shortNamesAreWholeWordsForEveryType() {
        for (Locale locale : List.of(Locale.GERMAN, Locale.ENGLISH)) {
            for (dev.inkboard.waste.type.WasteType type : dev.inkboard.waste.type.WasteType.values()) {
                String full = type.label(locale);
                String shortForm = type.shortLabel(locale);
                assertThat(shortForm).as(type + " " + locale).isNotBlank().doesNotContain("…");
                assertThat(shortForm.length()).as(type + " " + locale).isLessThanOrEqualTo(full.length());
            }
        }
        assertThat(dev.inkboard.waste.type.WasteType.PACKAGING.shortLabel(Locale.GERMAN)).isEqualTo("Gelb");
        assertThat(dev.inkboard.waste.type.WasteType.RESIDUAL.shortLabel(Locale.GERMAN)).isEqualTo("Rest");
        assertThat(WasteMessages.dayForms(LocalDate.of(2026, 12, 25), TODAY, Locale.GERMAN))
                .containsExactly("Fr 25.12.", "25.12.", "Fr");
        assertThat(WasteMessages.dayForms(LocalDate.of(2026, 12, 25), TODAY, Locale.ENGLISH))
                .containsExactly("Fri 25 Dec", "25 Dec", "Fri");
        assertThat(WasteMessages.dayForms(TODAY.plusDays(1), TODAY, Locale.GERMAN)).containsExactly("Morgen");
    }

    private static void save(BufferedImage image, Locale locale, int columns, int rows, String style,
            Scenario scenario) {
        try {
            Path dir = Path.of("target", "waste-layout");
            Files.createDirectories(dir);
            ImageIO.write(image, "png", dir.resolve(columns + "x" + rows + "-" + style + "-"
                    + scenario.name().toLowerCase(Locale.ROOT) + "-" + locale.getLanguage() + ".png").toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
