package dev.inkboard.mealplan.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.mealplan.demo.MealPlanDemoData;
import dev.inkboard.mealplan.domain.LocalizedName;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.testsupport.InMemoryWidgetData;
import dev.inkboard.mealplan.testsupport.Renders;
import dev.inkboard.spi.config.ConfigField;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.render.RenderContext;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The widget {@code mealplan.week} on in-memory data, rendered through the core's production pipeline. */
class MealWeekWidgetTest {

    private static final Instant NOW = MealPlanDemoData.NOW; // Wednesday 2026-12-09 17:30 Berlin

    private final InMemoryWidgetData data = new InMemoryWidgetData(MealPlanDemoData.slots(), MealPlanDemoData.entries());
    private final MealWeekWidget widget = new MealWeekWidget(data);
    private final PageRenderer renderer = Renders.renderer(widget);

    private BufferedImage render(String config, int w, int h, String locale, Instant at) {
        TargetData target = Renders.target(locale, 0);
        return Renders.page(renderer, List.of(Renders.widget(MealWeekWidget.ID, 0, 0, w, h, config)),
                Renders.context(target, at));
    }

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    @Test
    void schemaOffersTheSlotsFromTheDatabaseAndTheDocumentedOptions() {
        data.slots.save(new MealSlot("snack", LocalizedName.of("Snack", "Snack"), 40, false));

        var schema = widget.configSchema();

        assertThat(schema.fields()).extracting(ConfigField::key).containsExactly("slots", "range", "highlightToday",
                "hideEmptyDays", "showTitle", "style", "maxTextLength");
        List<ConfigOption> slots = schema.field("slots").orElseThrow().options();
        assertThat(slots).extracting(ConfigOption::value).containsExactly("breakfast", "lunch", "dinner", "snack");
        assertThat(slots.get(0).label().get(Locale.GERMAN)).isEqualTo("Frühstück");
        assertThat(slots.get(0).label().get(Locale.ENGLISH)).isEqualTo("Breakfast");
        assertThat(slots.get(3).label().get(Locale.GERMAN)).isEqualTo("Snack (inaktiv)");
        assertThat(schema.field("range").orElseThrow().options()).extracting(ConfigOption::value)
                .containsExactly("current-week", "next-7-days");
        assertThat(schema.defaults()).isEqualTo(json("{\"slots\":[],\"range\":\"current-week\",\"highlightToday\":true,"
                + "\"hideEmptyDays\":false,\"showTitle\":true,\"style\":\"auto\",\"maxTextLength\":40}"));
        assertThat(schema.validate(json("{\"slots\":[\"dinner\"],\"range\":\"next-7-days\"}"))).isEmpty();
        assertThat(schema.validate(json("{\"slots\":[\"brunch\"]}"))).isNotEmpty();
    }

    @Test
    void aSchemaWithoutDatabaseHasNoSlotOptionsInsteadOfFailing() {
        data.failure = new IllegalStateException("database down");

        assertThat(widget.configSchema().field("slots").orElseThrow().options()).isEmpty();
    }

    @Test
    void theConfigIsMappedToTheDomainConfig() {
        MealWidgetConfig config = MealWeekWidget.toConfig(widget.configSchema().resolve(json(
                "{\"slots\":[\"dinner\",\"lunch\"],\"range\":\"next-7-days\",\"highlightToday\":false,"
                        + "\"hideEmptyDays\":true,\"maxTextLength\":12}")));

        assertThat(config).isEqualTo(new MealWidgetConfig(List.of("dinner", "lunch"), MealWidgetRange.NEXT_7_DAYS,
                false, true, 12));
        assertThat(MealWeekWidget.toConfig(widget.configSchema().resolve(null))).isEqualTo(MealWidgetConfig.DEFAULT);
    }

    @Test
    void rendersTheCurrentWeekDeterministically() {
        BufferedImage first = render("{}", 12, 7, "de-DE", NOW);
        BufferedImage second = render("{}", 12, 7, "de-DE", NOW);

        assertThat(first.getWidth()).isEqualTo(1072);
        assertThat(first.getHeight()).isEqualTo(1448);
        assertThat(Renders.pixels(first)).isEqualTo(Renders.pixels(second));
        assertThat(Renders.grays(first)).hasSizeLessThanOrEqualTo(16).hasSizeGreaterThan(2);
        MealWidgetView view = data.lastView();
        assertThat(view.range().start()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(view.rows()).hasSize(7);
        assertThat(view.rows()).filteredOn(MealWidgetView.Row::highlighted).extracting(MealWidgetView.Row::date)
                .containsExactly(LocalDate.of(2026, 12, 9));
    }

    @Test
    void hideEmptyDaysDropsTheEmptySaturday() {
        BufferedImage all = render("{\"hideEmptyDays\":false}", 12, 7, "de-DE", NOW);
        assertThat(data.lastView().rows()).extracting(MealWidgetView.Row::dayOfWeek).contains(DayOfWeek.SATURDAY);

        BufferedImage hidden = render("{\"hideEmptyDays\":true}", 12, 7, "de-DE", NOW);
        assertThat(data.lastView().rows()).hasSize(6).extracting(MealWidgetView.Row::dayOfWeek)
                .doesNotContain(DayOfWeek.SATURDAY);
        assertThat(Renders.pixels(hidden)).isNotEqualTo(Renders.pixels(all));
    }

    @Test
    void hideEmptyDaysCountsOnlyTheShownSlots() {
        // Thursday has no breakfast: with only the breakfast column it is empty and hidden
        render("{\"hideEmptyDays\":true,\"slots\":[\"breakfast\"]}", 12, 7, "de-DE", NOW);

        assertThat(data.lastView().rows()).extracting(MealWidgetView.Row::dayOfWeek)
                .doesNotContain(DayOfWeek.THURSDAY, DayOfWeek.SATURDAY).hasSize(5);
        assertThat(data.lastView().columns()).extracting(MealWidgetView.Column::slotId).containsExactly("breakfast");
    }

    /** The week of the widget is the target's week (Europe/Berlin), also around midnight and across DST. */
    @ParameterizedTest
    @CsvSource({
            "2026-12-13T22:59:59Z, 2026-12-07, 2026-12-13",
            "2026-12-13T23:00:00Z, 2026-12-14, 2026-12-14",
            "2026-03-29T21:59:59Z, 2026-03-23, 2026-03-29",
            "2026-03-29T22:00:00Z, 2026-03-30, 2026-03-30",
            "2026-10-25T22:59:59Z, 2026-10-19, 2026-10-25",
            "2026-10-25T23:00:00Z, 2026-10-26, 2026-10-26"})
    void theWeekBoundaryIsMidnightInBerlin(String instant, String monday, String today) {
        render("{}", 12, 7, "de-DE", Instant.parse(instant));

        MealWidgetView view = data.lastView();
        assertThat(view.range().start()).isEqualTo(LocalDate.parse(monday));
        assertThat(view.range().end()).isEqualTo(LocalDate.parse(monday).plusDays(6));
        assertThat(view.rows()).filteredOn(MealWidgetView.Row::today).extracting(MealWidgetView.Row::date)
                .containsExactly(LocalDate.parse(today));
    }

    @Test
    void nextSevenDaysStartToday() {
        render("{\"range\":\"next-7-days\"}", 12, 7, "en-GB", NOW);

        MealWidgetView view = data.lastView();
        assertThat(view.range().start()).isEqualTo(LocalDate.of(2026, 12, 9));
        assertThat(view.range().end()).isEqualTo(LocalDate.of(2026, 12, 15));
    }

    @Test
    void reportsTheTimeOfItsDataForTheFooter() {
        TargetData target = Renders.target("de-DE", 0);
        RenderContext ctx = Renders.context(target, NOW);

        Renders.page(renderer, List.of(Renders.widget(MealWeekWidget.ID, 0, 0, 12, 7, "{}")), ctx);

        assertThat(ctx.dataReports()).singleElement().satisfies(report -> {
            assertThat(report.sourceId()).isEqualTo(MealWeekWidget.SOURCE_ID);
            assertThat(report.dataTime()).isEqualTo(NOW);
            assertThat(report.label().get(Locale.GERMAN)).isEqualTo("Essensplan");
        });
        assertThat(ctx.staleData()).isEmpty();
    }

    @Test
    void aFailingDatabaseGivesTheErrorBoxNotABrokenImage() {
        BufferedImage ok = render("{}", 12, 7, "de-DE", NOW);
        data.failure = new IllegalStateException("database down");
        TargetData target = Renders.target("de-DE", 0);
        RenderContext ctx = Renders.context(target, NOW);

        BufferedImage failed = Renders.page(renderer, List.of(Renders.widget(MealWeekWidget.ID, 0, 0, 12, 7, "{}")), ctx);

        assertThat(failed.getWidth()).isEqualTo(1072);
        assertThat(Renders.pixels(failed)).isNotEqualTo(Renders.pixels(ok));
        assertThat(Renders.grays(failed)).hasSizeGreaterThan(2);
        assertThat(ctx.dataReports()).as("no data, no report").isEmpty();
    }

    @Test
    void emptyPlanAndNoSlotsShowANoticeInsteadOfAGrid() {
        data.entries.all().forEach(e -> data.entries.delete(e.date(), e.slotId()));
        BufferedImage empty = render("{}", 6, 4, "de-DE", NOW);
        assertThat(data.lastView().isEmpty()).isTrue();

        List<MealSlot> inactive = new ArrayList<>();
        data.slots.findAll().forEach(s -> inactive.add(s.withActive(false)));
        inactive.forEach(data.slots::save);
        BufferedImage noSlots = render("{}", 6, 4, "de-DE", NOW);
        assertThat(data.lastView().columns()).isEmpty();
        assertThat(Renders.pixels(noSlots)).isNotEqualTo(Renders.pixels(empty));
    }

    @Test
    void tableAndListStylesDifferAndAutoPicksTheListWhenNarrow() {
        BufferedImage table = render("{\"style\":\"table\"}", 4, 8, "de-DE", NOW);
        BufferedImage list = render("{\"style\":\"list\"}", 4, 8, "de-DE", NOW);
        BufferedImage auto = render("{}", 4, 8, "de-DE", NOW);

        assertThat(Renders.pixels(table)).isNotEqualTo(Renders.pixels(list));
        assertThat(Renders.pixels(auto)).isEqualTo(Renders.pixels(list));
        assertThat(Renders.pixels(render("{}", 12, 8, "de-DE", NOW)))
                .isEqualTo(Renders.pixels(render("{\"style\":\"table\"}", 12, 8, "de-DE", NOW)));
    }

    @Test
    void theTableTextIsSizedFromWidthAndHeightNotOnlyFromTheRowHeight() {
        // M9 D gallery finding: a full-width table with ~48 px rows kept its text at 15 px
        RenderContext ctx = Renders.context(Renders.target("de-DE", 0), NOW);
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g = image.createGraphics();
        try {
            dev.inkboard.spi.render.TextPainter.applyHints(g);
            MealWidgetView lunch = data.view(MealWeekWidget.toConfig(widget.configSchema().resolve(
                    json("{\"slots\":[\"lunch\"]}"))), NOW, ctx.zone(), ctx.locale());
            int wide = MealWeekPainter.tableTextSize(g, new java.awt.Rectangle(0, 0, 1060, 380), lunch, ctx);
            assertThat(wide).isGreaterThanOrEqualTo(24);
            // three slots in a third of the width: smaller, but never below the minimum
            MealWidgetView all = data.view(MealWeekWidget.toConfig(widget.configSchema().resolve(json("{}"))), NOW,
                    ctx.zone(), ctx.locale());
            int narrow = MealWeekPainter.tableTextSize(g, new java.awt.Rectangle(0, 0, 520, 380), all, ctx);
            assertThat(narrow).isLessThan(wide).isGreaterThanOrEqualTo(MealWeekPainter.MIN_TEXT);
            // flat: the row height still limits it
            int flat = MealWeekPainter.tableTextSize(g, new java.awt.Rectangle(0, 0, 1060, 200), lunch, ctx);
            assertThat(flat).isLessThan(wide);
        } finally {
            g.dispose();
        }
    }

    @Test
    void germanAndEnglishDiffer() {
        assertThat(Renders.pixels(render("{}", 12, 7, "de-DE", NOW)))
                .isNotEqualTo(Renders.pixels(render("{}", 12, 7, "en-GB", NOW)));
    }

    @Test
    void theBundledFontHasEveryCharacterOfTheTexts() {
        List<String> texts = new ArrayList<>();
        MealPlanDemoData.entries().forEach(e -> texts.add(e.text()));
        texts.addAll(List.of("Frühstück", "Mittagessen", "Abendessen", "Essensplan · KW 50", "Mi 09.12.", "–", "…",
                "Größe Öl Übermaß ÄÖÜ äöüß"));
        for (String text : texts) {
            assertThat(BundledFonts.get().regular(20).canDisplayUpTo(text)).as(text).isEqualTo(-1);
            assertThat(BundledFonts.get().bold(20).canDisplayUpTo(text)).as(text).isEqualTo(-1);
        }
    }

    @Test
    void longMealTextsAreShortenedByGraphemeInTheModel() {
        data.entries.save(MealEntry.of(LocalDate.of(2026, 12, 12), "lunch",
                "Créme brûlée mit Erdbeeren und Vanillesoße und noch viel mehr"));
        render("{\"maxTextLength\":4}", 12, 7, "de-DE", NOW);

        MealWidgetView.Cell cell = data.lastView().rows().get(5).cells().get(1);
        assertThat(cell.text()).isEqualTo("Cré…");
        assertThat(cell.truncated()).isTrue();
    }
}
