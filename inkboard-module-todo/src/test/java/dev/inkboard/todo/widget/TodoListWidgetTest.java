package dev.inkboard.todo.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.config.FieldType;
import dev.inkboard.spi.render.DataReport;
import dev.inkboard.spi.render.GrayPalette;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.todo.demo.TodoDemoData;
import dev.inkboard.todo.domain.DueStatus;
import dev.inkboard.todo.domain.PersonRef;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The {@code todo.list} widget on the demo data: selection, highlighting, layout limits, robustness. */
class TodoListWidgetTest {

    private static final TodoListWidget WIDGET = new TodoListWidget(TodoDemoData.source());

    static RenderContext ctx(Locale locale) {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, locale, TodoDemoData.ZONE, null, null))
                .clock(Clock.fixed(TodoDemoData.NOW, ZoneOffset.UTC))
                .persons(TodoDemoData.spiPersons())
                .build();
    }

    static JsonObject config(String json) {
        return WIDGET.configSchema().resolve(Json.createReader(new StringReader(json)).readObject());
    }

    /** Renders without any clip into a canvas with a 40 px white margin around {@code bounds}. */
    static BufferedImage render(TodoListWidget widget, String config, Rectangle bounds, RenderContext ctx) {
        BufferedImage image = new BufferedImage(bounds.x + bounds.width + 40, bounds.y + bounds.height + 40,
                BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        widget.render(g, bounds, config(config), ctx);
        g.dispose();
        return image;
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

    static int darkPixels(BufferedImage image, Rectangle area) {
        int count = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                if (image.getRaster().getSample(x, y, 0) < 100) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    void schemaHasAPersonFilterAndValidDefaults() {
        var schema = WIDGET.configSchema();
        assertThat(schema.field("persons").orElseThrow().type()).isEqualTo(FieldType.PERSONS);
        assertThat(schema.validate(schema.defaults())).isEmpty();
        assertThat(schema.validate(Json.createObjectBuilder().add("maxItems", 0).build())).isNotEmpty();
        assertThat(WIDGET.id()).isEqualTo("todo.list");
        assertThat(WIDGET.minSize().w()).isLessThanOrEqualTo(WIDGET.defaultSize().w());
    }

    @Test
    void theConfigurationSelectsPersonsAndTheSharedList() {
        RenderContext ctx = ctx(Locale.GERMAN);
        assertThat(TodoListWidget.toConfig(config("{\"persons\":[\"1\"],\"includeShared\":false}"), ctx).orElseThrow()
                .persons()).containsExactly(PersonRef.person(1));
        assertThat(TodoListWidget.toConfig(config("{\"persons\":[\"1\"]}"), ctx).orElseThrow().persons())
                .containsExactlyInAnyOrder(PersonRef.person(1), PersonRef.SHARED);
        assertThat(TodoListWidget.toConfig(config("{}"), ctx).orElseThrow().allPersons()).isTrue();
        assertThat(TodoListWidget.toConfig(config("{\"includeShared\":false}"), ctx).orElseThrow().persons())
                .containsExactlyInAnyOrder(PersonRef.person(1), PersonRef.person(2));
        RenderContext nobody = RenderContext.builder(ctx.target()).clock(ctx.clock()).build();
        assertThat(TodoListWidget.toConfig(config("{\"includeShared\":false}"), nobody)).isEmpty();
    }

    @Test
    void theHouseholdListAloneIsPersonsShared() {
        RenderContext ctx = ctx(Locale.GERMAN);
        // M9 D: "shared" in the person filter; the editor offers it as "Gemeinsam / Haushalt"
        assertThat(WIDGET.configSchema().validate(config("{\"persons\":[\"shared\"]}"))).isEmpty();
        assertThat(TodoListWidget.toConfig(config("{\"persons\":[\"shared\"]}"), ctx).orElseThrow().persons())
                .containsExactly(PersonRef.SHARED);
        // chosen explicitly, the shared list is shown whatever includeShared says
        assertThat(TodoListWidget.toConfig(config("{\"persons\":[\"shared\"],\"includeShared\":false}"), ctx)
                .orElseThrow().persons()).containsExactly(PersonRef.SHARED);
        assertThat(TodoListWidget.toConfig(config("{\"persons\":[\"shared\",\"2\"],\"includeShared\":false}"), ctx)
                .orElseThrow().persons()).containsExactlyInAnyOrder(PersonRef.SHARED, PersonRef.person(2));
    }

    @Test
    void theHouseholdListIsHeadedHousehold() {
        assertThat(TodoListWidget.headingKey(config("{\"persons\":[\"shared\"]}"))).isEqualTo("heading.household");
        assertThat(TodoListWidget.headingKey(config("{\"persons\":[\"shared\",\"1\"]}"))).isEqualTo("heading");
        assertThat(TodoListWidget.headingKey(config("{}"))).isEqualTo("heading");
        assertThat(TodoMessages.get(Locale.GERMAN, "heading.household")).isEqualTo("Haushalt");
        assertThat(TodoMessages.get(Locale.ENGLISH, "heading.household")).isEqualTo("Household");
        // the drawn heading (left part of the heading band) is not the one of a mixed list
        Rectangle bounds = new Rectangle(0, 0, 500, 300);
        Rectangle heading = new Rectangle(0, 0, 300, 40);
        BufferedImage household = render(WIDGET, "{\"persons\":[\"shared\"]}", bounds, ctx(Locale.GERMAN));
        int[] a = household.getRaster().getPixels(0, 0, heading.width, heading.height, (int[]) null);
        BufferedImage both = render(WIDGET, "{\"persons\":[\"shared\",\"1\"]}", bounds, ctx(Locale.GERMAN));
        int[] b = both.getRaster().getPixels(0, 0, heading.width, heading.height, (int[]) null);
        assertThat(Arrays.equals(a, b)).isFalse();
        assertThat(darkPixels(household, heading)).isPositive();
    }

    @Test
    void onlyTheSelectedPersonsOpenTodosAreShownOverdueFirstAndHighlighted() {
        RenderContext ctx = ctx(Locale.GERMAN);
        TodoWidgetConfig anna = TodoListWidget.toConfig(config("{\"persons\":[\"1\"],\"includeShared\":false}"), ctx)
                .orElseThrow();
        TodoWidgetView view = TodoDemoData.source().view(anna, TodoDemoData.NOW, TodoDemoData.ZONE);

        assertThat(view.rows()).isNotEmpty().allSatisfy(row -> {
            assertThat(row.person()).isEqualTo(PersonRef.person(1));
            assertThat(row.struckThrough()).isFalse();
        });
        assertThat(view.rows().getFirst().title()).isEqualTo("Zahnarzttermin für Ben vereinbaren");
        assertThat(view.rows().getFirst().highlighted()).isTrue();
        assertThat(view.rows().stream().filter(TodoWidgetView.Row::highlighted))
                .allSatisfy(row -> assertThat(row.dueStatus()).isEqualTo(DueStatus.OVERDUE));

        // rendered: the first row has the black bar of the highlight on its left, the others none
        Rectangle bounds = new Rectangle(20, 20, 700, 600);
        BufferedImage image = render(WIDGET, "{\"persons\":[\"1\"],\"includeShared\":false,\"showHeading\":false}",
                bounds, ctx);
        int barX = bounds.x + 2;
        int firstRowY = bounds.y + 20;
        assertThat(image.getRaster().getSample(barX, firstRowY, 0)).isZero();
        assertThat(image.getRaster().getSample(barX, bounds.y + 300, 0)).isEqualTo(255);
    }

    @Test
    void dueLabelsUseTheTargetZoneAndLanguage() {
        RenderContext de = ctx(Locale.GERMAN);
        RenderContext en = ctx(Locale.ENGLISH);
        TodoWidgetView view = TodoDemoData.source().view(TodoWidgetConfig.DEFAULT.withMaxItems(20), TodoDemoData.NOW,
                TodoDemoData.ZONE);
        List<String> german = view.rows().stream().map(row -> TodoListWidget.dueLabel(row, de)).toList();
        List<String> english = view.rows().stream().map(row -> TodoListWidget.dueLabel(row, en)).toList();

        assertThat(german).contains("überfällig seit gestern", "überfällig 12:00", "heute 18:00", "heute", "morgen",
                "Sa 12.12.", "");
        assertThat(english).contains("overdue since yesterday", "today 18:00", "tomorrow", "Sat 12 Dec");
    }

    @Test
    void renderingIsDeterministicAndHasAtMostSixteenGraysAfterQuantization() {
        RenderContext ctx = ctx(Locale.GERMAN);
        Rectangle bounds = new Rectangle(0, 0, 1072, 900);
        String config = "{\"done\":\"recent\",\"maxItems\":20}";
        BufferedImage first = render(WIDGET, config, bounds, ctx(Locale.GERMAN));
        BufferedImage second = render(WIDGET, config, bounds, ctx);
        byte[] a = ((java.awt.image.DataBufferByte) first.getRaster().getDataBuffer()).getData();
        byte[] b = ((java.awt.image.DataBufferByte) second.getRaster().getDataBuffer()).getData();
        assertThat(Arrays.equals(a, b)).isTrue();

        GrayPalette palette = new GrayPalette(16);
        Set<Integer> grays = new HashSet<>();
        for (byte value : a) {
            grays.add(palette.nearest(value & 0xff));
        }
        assertThat(grays).hasSizeLessThanOrEqualTo(16).hasSizeGreaterThan(2);
        assertThat(darkPixels(first, bounds)).isGreaterThan(5_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"small", "medium", "large"})
    void onlyWholeRowsAreDrawnNothingOutsideTheBounds(String size) {
        RenderContext ctx = ctx(Locale.GERMAN);
        for (int height = 20; height <= 900; height += 37) {
            for (int width : new int[] {150, 260, 530, 1060}) {
                Rectangle bounds = new Rectangle(40, 40, width, height);
                BufferedImage image = render(WIDGET, "{\"done\":\"recent\",\"maxItems\":30,\"textSize\":\"" + size
                        + "\"}", bounds, ctx);
                assertThat(outsideIsWhite(image, bounds)).as("%s %dx%d", size, width, height).isTrue();
            }
        }
    }

    @Test
    void theDataTimeIsReportedForTheFooter() {
        RenderContext ctx = ctx(Locale.GERMAN);
        render(WIDGET, "{}", new Rectangle(0, 0, 500, 500), ctx);
        assertThat(ctx.dataReports()).extracting(DataReport::sourceId).containsExactly(TodoListWidget.SOURCE_ID);
        assertThat(ctx.dataReports().getFirst().dataTime()).isEqualTo(TodoDemoData.NOW);
        assertThat(ctx.staleData()).isEmpty();
    }

    @Test
    void aFailingReadBecomesTheErrorBox() {
        RenderContext ctx = ctx(Locale.ENGLISH);
        TodoListWidget failing = new TodoListWidget(TodoDemoData.failingSource());
        Rectangle bounds = new Rectangle(10, 10, 600, 300);
        BufferedImage image = render(failing, "{}", bounds, ctx);
        assertThat(darkPixels(image, bounds)).isGreaterThan(500);
        assertThat(outsideIsWhite(image, bounds)).isTrue();
        assertThat(ctx.dataReports()).isEmpty();
    }

    @Test
    void nothingToDoIsSaidInsteadOfAnEmptyBox() {
        RenderContext ctx = ctx(Locale.ENGLISH);
        TodoListWidget empty = new TodoListWidget((config, now, zone) -> new TodoWidgetView(List.of(), 0));
        BufferedImage image = render(empty, "{\"showHeading\":false}", new Rectangle(0, 0, 400, 200), ctx);
        assertThat(darkPixels(image, new Rectangle(0, 0, 400, 60))).isGreaterThan(50);
    }
}
