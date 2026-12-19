package dev.inkboard.todo.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.todo.demo.TodoDemoData;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Text layout of {@code todo.list} in widgets of 3, 4, 6 and 12 grid columns on the reference device, in
 * German and English, at every text size: nothing is drawn outside the widget, no title line or due label is
 * wider than its room, a due label is always one of its complete forms (never cut mid-word, never "…"),
 * long words are hyphenated.
 */
class TodoListWidgetLayoutTest {

    private static final int DEVICE_WIDTH = 1072;
    /** The renderer's gap around every widget ({@code PageRenderer}: 8 px each side). */
    private static final int WIDGET_GAP = 8;

    static Stream<Arguments> widths() {
        Stream.Builder<Arguments> args = Stream.builder();
        for (Locale locale : List.of(Locale.GERMAN, Locale.ENGLISH)) {
            for (int columns : new int[] {3, 4, 6, 12}) {
                for (String size : List.of("small", "medium", "large")) {
                    args.add(Arguments.of(locale, columns, size));
                }
            }
        }
        return args.build();
    }

    /** The inner width of a widget of {@code columns} grid columns, as the page renderer hands it over. */
    static int widgetWidth(int columns) {
        return Math.floorDiv(columns * DEVICE_WIDTH, 12) - 2 * WIDGET_GAP;
    }

    private static Graphics2D graphics() {
        Graphics2D g = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY).createGraphics();
        TextPainter.applyHints(g);
        return g;
    }

    @ParameterizedTest(name = "{0} {1} columns {2}")
    @MethodSource("widths")
    void dueLabelsDegradeToWholeFormsAndNothingOverflows(Locale locale, int columns, String size) {
        RenderContext ctx = TodoListWidgetTest.ctx(locale);
        Rectangle bounds = new Rectangle(40, 40, widgetWidth(columns), 1300);
        String json = "{\"done\":\"recent\",\"maxItems\":30,\"textSize\":\"" + size + "\"}";
        TodoWidgetSource layoutData = TodoDemoData.layoutSource();
        for (TodoWidgetSource source : List.of(layoutData, TodoDemoData.source())) {
            TodoListWidget widget = new TodoListWidget(source);
            BufferedImage image = TodoListWidgetTest.render(widget, json, bounds, ctx);
            assertThat(TodoListWidgetTest.outsideIsWhite(image, bounds)).as("pixels outside the widget").isTrue();

            TodoWidgetView view = source.view(TodoListWidget.toConfig(TodoListWidgetTest.config(json), ctx)
                    .orElseThrow(), TodoDemoData.NOW, TodoDemoData.ZONE);
            Graphics2D g = graphics();
            TodoListWidget.RowLayout layout = TodoListWidget.rowLayout(g, bounds, TodoListWidgetTest.config(json),
                    ctx, view);
            TodoListWidget.Geometry geo = layout.geometry();
            TodoListWidget.TextSize textSize = TodoListWidget.TextSize.parse(size);
            FontMetrics bold = g.getFontMetrics(ctx.fonts().bold(ctx.px(textSize.fontSize)));
            for (TodoListWidget.Line line : layout.lines()) {
                String title = line.row().title();
                List<String> forms = TodoListWidget.dueLabels(line.row(), ctx);
                if (line.row().struckThrough() || forms.isEmpty()) {
                    assertThat(line.due()).isEmpty();
                } else {
                    assertThat(line.due()).as("due label of %s", title).isIn(forms);
                }
                if (line.due().isEmpty() && !forms.isEmpty() && !line.row().struckThrough()) {
                    // dropped only if not even the shortest form fits across the whole row
                    assertThat(bold.stringWidth(forms.getLast()) + 2 * geo.pad())
                            .as("dropped due label of %s", title).isGreaterThan(geo.right() - geo.left());
                }
                assertThat(line.due()).doesNotContain("…");
                int column = geo.right() - geo.textLeft();
                if (!line.due().isEmpty()) {
                    int labelWidth = bold.stringWidth(line.due()) + 2 * geo.pad();
                    if (line.dueBelow()) {
                        assertThat(line.dueX() - geo.pad()).isGreaterThanOrEqualTo(bounds.x);
                        assertThat(line.dueX() - geo.pad() + labelWidth).isLessThanOrEqualTo(geo.right());
                    } else {
                        assertThat(labelWidth).isLessThanOrEqualTo(column / 2);
                    }
                }
                FontMetrics titleMetrics = line.row().highlighted() || line.row().highPriority() ? bold
                        : g.getFontMetrics(ctx.fonts().regular(ctx.px(textSize.fontSize)));
                for (String text : line.title()) {
                    assertThat(titleMetrics.stringWidth(text)).as("title line '%s'", text)
                            .isLessThanOrEqualTo(column);
                }
                assertThat(line.title()).hasSizeLessThanOrEqualTo(textSize.titleLines);
            }
            // in the layout data set every open row has a due date: it must stay visible in some form
            if (source == layoutData && columns >= 4) {
                assertThat(layout.lines()).allSatisfy(line -> assertThat(line.due()).isNotEmpty());
            }
            g.dispose();
        }
    }

    @ParameterizedTest(name = "{0} {1} columns {2}")
    @MethodSource("widths")
    void longWordsAreHyphenatedNotCutBare(Locale locale, int columns, String size) {
        RenderContext ctx = TodoListWidgetTest.ctx(locale);
        Rectangle bounds = new Rectangle(0, 0, widgetWidth(columns), 1300);
        String json = "{\"textSize\":\"" + size + "\"}";
        TodoWidgetView view = TodoDemoData.layoutSource().view(TodoListWidget.toConfig(TodoListWidgetTest.config(json),
                ctx).orElseThrow(), TodoDemoData.NOW, TodoDemoData.ZONE);
        Graphics2D g = graphics();
        List<TodoListWidget.Line> lines = TodoListWidget.rowLayout(g, bounds, TodoListWidgetTest.config(json), ctx,
                view).lines();
        g.dispose();
        for (TodoListWidget.Line line : lines) {
            List<String> title = line.title();
            String[] words = line.row().title().split(" ");
            for (int i = 0; i < title.size() - 1; i++) {
                String text = title.get(i);
                String lastWordPiece = text.substring(text.lastIndexOf(' ') + 1);
                boolean wholeWord = List.of(words).contains(lastWordPiece);
                // a line ends with a whole word, or with a word piece that carries a hyphen
                assertThat(wholeWord || lastWordPiece.endsWith("-"))
                        .as("line '%s' of '%s'", text, line.row().title()).isTrue();
            }
        }
    }
}
