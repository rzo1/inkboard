package dev.inkboard.mealplan.widget;

import dev.inkboard.mealplan.domain.IsoWeek;
import dev.inkboard.spi.render.GrayPalette;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.List;
import java.util.Locale;

/**
 * Draws a {@link MealWidgetView}: a table (days as rows, slots as columns) when the columns are wide
 * enough, otherwise a list (per day the meals below each other). Integer geometry and the bundled
 * font only, so the same view and size always give the same pixels. Texts are fitted by grapheme
 * cluster ({@link GraphemeText}).
 */
final class MealWeekPainter {

    /** How the widget lays out its rows. */
    enum Style {
        AUTO, TABLE, LIST;

        static Style parse(String value) {
            return switch (value == null ? "" : value) {
                case "table" -> TABLE;
                case "list" -> LIST;
                default -> AUTO;
            };
        }
    }

    /** Narrowest slot column (reference pixels) for which {@link Style#AUTO} still picks the table. */
    static final int MIN_TABLE_COLUMN = 150;

    private MealWeekPainter() {
    }

    static void paint(Graphics2D g, Rectangle bounds, MealWidgetView view, MealWidgetRange range, Style style,
            boolean showTitle, RenderContext ctx) {
        Locale locale = ctx.locale();
        GrayPalette palette = ctx.palette();
        int insetX = ctx.px(6);
        int insetY = ctx.px(4);
        Rectangle area = new Rectangle(bounds.x + insetX, bounds.y + insetY, bounds.width - 2 * insetX,
                bounds.height - 2 * insetY);
        if (area.width < 8 || area.height < 8) {
            return;
        }
        int y = area.y;
        if (showTitle && area.height >= ctx.px(90)) {
            y = title(g, area, view, range, ctx);
        }
        Rectangle body = new Rectangle(area.x, y, area.width, area.y + area.height - y);
        if (view.columns().isEmpty()) {
            notice(g, body, MealPlanMessages.get(locale, "render.noSlots"), ctx);
            return;
        }
        if (view.rows().isEmpty() || view.isEmpty()) {
            notice(g, body, MealPlanMessages.get(locale, "render.empty"), ctx);
            return;
        }
        Layout layout = Layout.of(g, body, view, ctx);
        boolean table = switch (style) {
            case TABLE -> true;
            case LIST -> false;
            case AUTO -> layout.slotWidth >= ctx.px(MIN_TABLE_COLUMN);
        };
        // a table needs the header plus one whole text line per day; otherwise the list (which itself
        // falls back to one line per day) draws whole lines only
        table = table && layout.fits(g, body, view.rows().size());
        if (table) {
            table(g, body, view, layout, ctx);
        } else {
            list(g, body, view, ctx);
        }
        g.setColor(palette.black());
    }

    /** The text size the table would use in {@code body} (for tests). */
    static int tableTextSize(Graphics2D g, Rectangle body, MealWidgetView view, RenderContext ctx) {
        return Layout.of(g, body, view, ctx).text.getSize();
    }

    /** @return y below the title and its rule */
    private static int title(Graphics2D g, Rectangle area, MealWidgetView view, MealWidgetRange range,
            RenderContext ctx) {
        Locale locale = ctx.locale();
        String text = range == MealWidgetRange.NEXT_7_DAYS
                ? MealPlanMessages.get(locale, "render.title.range",
                        MealPlanMessages.dayLabel(locale, view.range().start()),
                        MealPlanMessages.dayLabel(locale, view.range().end()))
                : MealPlanMessages.get(locale, "render.title.week",
                        String.valueOf(IsoWeek.of(view.range().start()).week()));
        int size = Math.max(ctx.px(18), Math.min(ctx.px(30), area.height / 8));
        g.setFont(ctx.fonts().bold(size));
        FontMetrics metrics = g.getFontMetrics();
        g.setColor(ctx.palette().black());
        TextPainter.drawString(g, GraphemeText.ellipsize(text, metrics, area.width), area.x, area.y + metrics.getAscent());
        int rule = Math.max(2, ctx.px(2));
        int ruleY = area.y + metrics.getHeight() + ctx.px(2);
        g.fillRect(area.x, ruleY, area.width, rule);
        return ruleY + rule + ctx.px(6);
    }

    private static void notice(Graphics2D g, Rectangle body, String text, RenderContext ctx) {
        if (body.height < 4) {
            return;
        }
        int size = Math.max(ctx.px(16), Math.min(ctx.px(28), body.height / 3));
        g.setFont(ctx.fonts().regular(size));
        g.setColor(ctx.palette().dark());
        FontMetrics metrics = g.getFontMetrics();
        // whole lines only: nothing if not even one fits
        List<String> lines = GraphemeText.wrap(text, metrics, body.width, body.height / metrics.getHeight());
        int top = body.y + Math.max(0, (body.height - lines.size() * metrics.getHeight()) / 2);
        for (String line : lines) {
            TextPainter.drawLine(g, line, body.x, top + metrics.getAscent(), body.width, TextPainter.Align.CENTER);
            top += metrics.getHeight();
        }
    }

    /** Largest text size of the table and the list (reference pixels). */
    static final int MAX_TEXT = 32;
    /** Smallest text size of the table and the list before the list falls back to one line per day. */
    static final int MIN_TEXT = 16;

    /**
     * Font sizes and column widths of the table. The size is the largest (from {@link #MAX_TEXT} down to
     * {@link #MIN_TEXT}) at which, with the row height the widget gives, every day label and every meal fits its
     * cell without "…" (meals wrapped and hyphenated); so a wide widget gets large text and a narrow or flat one
     * smaller text, never below the minimum.
     */
    private record Layout(Font text, Font bold, Font header, int headerHeight, int rowHeight, int dayWidth,
            int slotWidth, int cellPad) {

        static Layout of(Graphics2D g, Rectangle body, MealWidgetView view, RenderContext ctx) {
            Layout layout = null;
            for (int size = ctx.px(MAX_TEXT); size >= ctx.px(MIN_TEXT); size--) {
                layout = at(g, body, view, ctx, size);
                if (layout.fits(g, body, view.rows().size()) && layout.textFits(g, view, ctx)) {
                    return layout;
                }
            }
            return layout != null ? layout : at(g, body, view, ctx, ctx.px(MIN_TEXT));
        }

        private static Layout at(Graphics2D g, Rectangle body, MealWidgetView view, RenderContext ctx, int size) {
            int rows = view.rows().size();
            Font text = ctx.fonts().regular(size);
            Font bold = ctx.fonts().bold(size);
            Font header = ctx.fonts().bold(Math.max(ctx.px(14), size * 4 / 5));
            int headerHeight = g.getFontMetrics(header).getHeight() + ctx.px(6);
            int rowHeight = Math.max(1, (body.height - headerHeight) / rows);
            int cellPad = Math.max(ctx.px(4), Math.min(ctx.px(8), size / 4));
            FontMetrics boldMetrics = g.getFontMetrics(bold);
            int dayWidth = 0;
            for (MealWidgetView.Row row : view.rows()) {
                dayWidth = Math.max(dayWidth, TextPainter.width(boldMetrics, MealPlanMessages.dayLabel(ctx.locale(), row.date())));
            }
            dayWidth = Math.min(dayWidth + 2 * cellPad + ctx.px(6), body.width / 3);
            int slotWidth = (body.width - dayWidth) / Math.max(1, view.columns().size());
            return new Layout(text, bold, header, headerHeight, rowHeight, dayWidth, slotWidth, cellPad);
        }

        /** True if the header and, per day, the padding plus one whole line (incl. descent) fit. */
        boolean fits(Graphics2D g, Rectangle body, int rows) {
            int line = Math.max(g.getFontMetrics(text).getHeight(), g.getFontMetrics(bold).getHeight());
            return rowHeight >= cellPad + line && headerHeight + rows * rowHeight <= body.height;
        }

        /** Every day label fits its column and every meal its cell (in the row's lines) without being cut. */
        boolean textFits(Graphics2D g, MealWidgetView view, RenderContext ctx) {
            FontMetrics boldMetrics = g.getFontMetrics(bold);
            int columns = view.columns().size();
            for (MealWidgetView.Row row : view.rows()) {
                int dayRoom = dayWidth - 2 * cellPad - (row.highlighted() ? ctx.px(6) : 0);
                if (TextPainter.width(boldMetrics, MealPlanMessages.dayLabel(ctx.locale(), row.date())) > dayRoom) {
                    return false;
                }
                FontMetrics metrics = g.getFontMetrics(row.highlighted() ? bold : text);
                int lines = maxLines(metrics);
                for (int c = 0; c < columns; c++) {
                    MealWidgetView.Cell cell = row.cells().get(c);
                    if (!cell.hasMeal()) {
                        continue;
                    }
                    int width = slotWidth - 2 * cellPad; // the last column may be a few pixels wider
                    List<String> wrapped = GraphemeText.wrap(cell.text(), metrics, width, Integer.MAX_VALUE,
                            ctx.locale());
                    if (wrapped.size() > lines) {
                        return false;
                    }
                    for (String line : wrapped) {
                        if (TextPainter.width(metrics, line) > width) {
                            return false;
                        }
                    }
                }
            }
            return true;
        }

        /** Lines of text a row has room for, with the padding above (at least one). */
        int maxLines(FontMetrics metrics) {
            return Math.max(1, (rowHeight - cellPad) / metrics.getHeight());
        }
    }

    private static void table(Graphics2D g, Rectangle body, MealWidgetView view, Layout layout, RenderContext ctx) {
        GrayPalette palette = ctx.palette();
        Locale locale = ctx.locale();
        int columns = view.columns().size();
        int line = ctx.px(1);

        // header: slot names
        g.setFont(layout.header);
        FontMetrics headerMetrics = g.getFontMetrics();
        g.setColor(palette.dark());
        for (int c = 0; c < columns; c++) {
            int x = columnX(body, layout, c, columns);
            int width = columnX(body, layout, c + 1, columns) - x;
            TextPainter.drawString(g, GraphemeText.ellipsize(view.columns().get(c).label(), headerMetrics, width - 2 * layout.cellPad),
                    x + layout.cellPad, body.y + headerMetrics.getAscent() + ctx.px(2));
        }
        int top = body.y + layout.headerHeight;
        g.setColor(palette.black());
        g.fillRect(body.x, top - Math.max(2, ctx.px(2)), body.width, Math.max(2, ctx.px(2)));

        List<MealWidgetView.Row> rows = view.rows();
        for (int r = 0; r < rows.size(); r++) {
            MealWidgetView.Row row = rows.get(r);
            int y = top + r * layout.rowHeight;
            int height = layout.rowHeight;
            if (row.highlighted()) {
                g.setColor(palette.light());
                g.fillRect(body.x, y, body.width, height);
                g.setColor(palette.black());
                g.fillRect(body.x, y, ctx.px(6), height);
            }
            if (r > 0) {
                g.setColor(palette.medium());
                g.fillRect(body.x, y, body.width, line);
            }
            Font dayFont = row.highlighted() || row.today() ? layout.bold : layout.text;
            g.setFont(dayFont);
            FontMetrics dayMetrics = g.getFontMetrics();
            g.setColor(row.past() ? palette.dark() : palette.black());
            int dayX = body.x + layout.cellPad + (row.highlighted() ? ctx.px(6) : 0);
            TextPainter.drawString(g, GraphemeText.ellipsize(MealPlanMessages.dayLabel(locale, row.date()), dayMetrics,
                    layout.dayWidth - (dayX - body.x) - layout.cellPad), dayX, y + layout.cellPad + dayMetrics.getAscent());

            g.setFont(row.highlighted() ? layout.bold : layout.text);
            FontMetrics metrics = g.getFontMetrics();
            int maxLines = layout.maxLines(metrics);
            for (int c = 0; c < columns; c++) {
                int x = columnX(body, layout, c, columns);
                int width = columnX(body, layout, c + 1, columns) - x - 2 * layout.cellPad;
                MealWidgetView.Cell cell = row.cells().get(c);
                int baseline = y + layout.cellPad + metrics.getAscent();
                if (!cell.hasMeal()) {
                    g.setColor(palette.medium());
                    TextPainter.drawString(g, MealPlanMessages.get(locale, "render.none"), x + layout.cellPad, baseline);
                    continue;
                }
                g.setColor(row.past() ? palette.dark() : palette.black());
                for (String text : GraphemeText.wrap(cell.text(), metrics, width, maxLines, locale)) {
                    TextPainter.drawString(g, text, x + layout.cellPad, baseline);
                    baseline += metrics.getHeight();
                }
            }
        }
        // column separators over the rows
        g.setColor(palette.medium());
        int bottom = top + rows.size() * layout.rowHeight;
        for (int c = 0; c < columns; c++) {
            g.fillRect(columnX(body, layout, c, columns) - line, top, line, bottom - top);
        }
    }

    /**
     * Left edge of slot column {@code c}; {@code c == columns} gives the right edge of the table (the
     * last column takes the remainder of the integer division). Lines are filled rectangles, so they
     * always cover whole pixels.
     */
    private static int columnX(Rectangle body, Layout layout, int c, int columns) {
        return c >= columns ? body.x + body.width : body.x + layout.dayWidth + c * layout.slotWidth;
    }

    /**
     * The list: per day its meals one per line ("Frühstück: Müsli"), in one of two forms, whichever allows the
     * larger text: the day label on a line of its own above the meals, or the day label in a column to the left of
     * them (saves a line per day; needs the width). Below {@link #MIN_TEXT} even in the better form: {@link #compact}.
     */
    private static void list(Graphics2D g, Rectangle body, MealWidgetView view, RenderContext ctx) {
        List<MealWidgetView.Row> rows = view.rows();
        int mealLines = 0;
        for (MealWidgetView.Row row : rows) {
            mealLines += Math.max(1, (int) row.cells().stream().filter(MealWidgetView.Cell::hasMeal).count());
        }
        int gap = ctx.px(6);
        int stacked = listSize(g, body, ctx, mealLines + rows.size(), rows.size() * gap);
        int side = listSize(g, body, ctx, mealLines, rows.size() * gap);
        int dayColumn = dayColumn(g, ctx.fonts().bold(side), view, ctx);
        boolean sideBySide = side > stacked && body.width - dayColumn >= body.width * 11 / 20;
        int size = sideBySide ? side : stacked;
        if (size < ctx.px(MIN_TEXT)) {
            compact(g, body, view, ctx);
            return;
        }
        paintList(g, body, view, ctx, size, sideBySide ? dayColumn : 0);
    }

    /** The largest size up to {@link #MAX_TEXT} at which {@code lines} lines plus {@code extra} fit the height. */
    private static int listSize(Graphics2D g, Rectangle body, RenderContext ctx, int lines, int extra) {
        int size = ctx.px(MAX_TEXT) - ctx.px(4);
        while (size > 1 && lines * g.getFontMetrics(ctx.fonts().regular(size)).getHeight() + extra > body.height) {
            size--;
        }
        return size;
    }

    /** Width of the left day column of the side-by-side list: the widest day label plus a gap. */
    private static int dayColumn(Graphics2D g, Font bold, MealWidgetView view, RenderContext ctx) {
        FontMetrics metrics = g.getFontMetrics(bold);
        int width = 0;
        for (MealWidgetView.Row row : view.rows()) {
            width = Math.max(width, TextPainter.width(metrics, MealPlanMessages.dayLabel(ctx.locale(), row.date())));
        }
        return width + ctx.px(6) + ctx.px(14) + ctx.px(6);
    }

    /**
     * Draws the list at {@code size}; {@code dayColumn > 0}: day labels in a left column of that width, else on a
     * line of their own above the meals.
     */
    private static void paintList(Graphics2D g, Rectangle body, MealWidgetView view, RenderContext ctx, int size,
            int dayColumn) {
        GrayPalette palette = ctx.palette();
        Locale locale = ctx.locale();
        boolean labels = view.columns().size() > 1;
        boolean side = dayColumn > 0;
        int gap = ctx.px(6);
        Font text = ctx.fonts().regular(size);
        Font bold = ctx.fonts().bold(size);
        FontMetrics metrics = g.getFontMetrics(text);
        int lineHeight = metrics.getHeight();
        int bar = ctx.px(6);
        int indent = side ? dayColumn : ctx.px(14);
        int bottom = body.y + body.height;
        int y = body.y;
        for (MealWidgetView.Row row : view.rows()) {
            List<MealWidgetView.Cell> meals = row.cells().stream().filter(MealWidgetView.Cell::hasMeal).toList();
            int blockLines = (side ? 0 : 1) + Math.max(1, meals.size());
            if (y + lineHeight > bottom) {
                break;
            }
            int blockHeight = Math.min(blockLines * lineHeight + gap / 2, bottom - y);
            int left = body.x;
            if (row.highlighted()) {
                g.setColor(palette.light());
                g.fillRect(body.x, y, body.width, blockHeight);
                g.setColor(palette.black());
                g.fillRect(body.x, y, bar, blockHeight);
                left += bar + ctx.px(6);
            }
            int width = body.x + body.width - left;
            g.setFont(bold);
            FontMetrics boldMetrics = g.getFontMetrics();
            g.setColor(row.past() ? palette.dark() : palette.black());
            int dayRoom = side ? body.x + dayColumn - left - ctx.px(6) : width;
            TextPainter.drawString(g, GraphemeText.ellipsize(MealPlanMessages.dayLabel(locale, row.date()), boldMetrics,
                    dayRoom), left, y + boldMetrics.getAscent());
            int mealLeft = side ? body.x + dayColumn : left + indent;
            if (!side) {
                y += lineHeight;
            }
            if (meals.isEmpty()) {
                if (y + lineHeight <= bottom) {
                    g.setFont(text);
                    g.setColor(palette.medium());
                    TextPainter.drawString(g, MealPlanMessages.get(locale, "render.none"), mealLeft,
                            y + metrics.getAscent());
                }
                y += lineHeight + gap;
                continue;
            }
            for (MealWidgetView.Cell cell : meals) {
                if (y + lineHeight > bottom) {
                    break;
                }
                int x = mealLeft;
                int available = body.x + body.width - mealLeft;
                if (labels) {
                    String label = label(view, cell.slotId()) + ": ";
                    g.setFont(text);
                    g.setColor(palette.dark());
                    String shown = GraphemeText.ellipsize(label, g.getFontMetrics(), available / 2);
                    TextPainter.drawString(g, shown, x, y + metrics.getAscent());
                    int used = TextPainter.width(g.getFontMetrics(), shown);
                    x += used;
                    available -= used;
                }
                g.setFont(row.highlighted() ? bold : text);
                g.setColor(row.past() ? palette.dark() : palette.black());
                TextPainter.drawString(g, GraphemeText.ellipsize(cell.text(), g.getFontMetrics(), available), x,
                        y + metrics.getAscent());
                y += lineHeight;
            }
            y += gap;
        }
    }

    /** One line per day (day, then the meals joined by " · "), for widgets too small for the list. */
    private static void compact(Graphics2D g, Rectangle body, MealWidgetView view, RenderContext ctx) {
        GrayPalette palette = ctx.palette();
        Locale locale = ctx.locale();
        List<MealWidgetView.Row> rows = view.rows();
        int size = ctx.px(26);
        int min = ctx.px(12);
        FontMetrics metrics = g.getFontMetrics(ctx.fonts().regular(size));
        while (size > min && rows.size() * metrics.getHeight() > body.height) {
            size--;
            metrics = g.getFontMetrics(ctx.fonts().regular(size));
        }
        Font text = ctx.fonts().regular(size);
        Font bold = ctx.fonts().bold(size);
        int lineHeight = metrics.getHeight();
        int dayWidth = 0;
        for (MealWidgetView.Row row : rows) {
            dayWidth = Math.max(dayWidth, g.getFontMetrics(bold).stringWidth(MealPlanMessages.dayLabel(locale, row.date())));
        }
        int bar = ctx.px(4);
        int left = body.x + bar + ctx.px(4);
        int textX = Math.min(left + dayWidth + ctx.px(10), body.x + body.width / 2);
        int y = body.y;
        for (MealWidgetView.Row row : rows) {
            if (y + lineHeight > body.y + body.height) {
                break;
            }
            if (row.highlighted()) {
                g.setColor(palette.light());
                g.fillRect(body.x, y, body.width, lineHeight);
                g.setColor(palette.black());
                g.fillRect(body.x, y, bar, lineHeight);
            }
            Color color = row.past() ? palette.dark() : palette.black();
            g.setFont(bold);
            g.setColor(color);
            TextPainter.drawString(g, GraphemeText.ellipsize(MealPlanMessages.dayLabel(locale, row.date()), g.getFontMetrics(),
                    textX - left - ctx.px(4)), left, y + metrics.getAscent());
            List<String> meals = row.cells().stream().filter(MealWidgetView.Cell::hasMeal)
                    .map(MealWidgetView.Cell::text).toList();
            g.setFont(row.highlighted() ? bold : text);
            if (meals.isEmpty()) {
                g.setColor(palette.medium());
                TextPainter.drawString(g, MealPlanMessages.get(locale, "render.none"), textX, y + metrics.getAscent());
            } else {
                TextPainter.drawString(g, GraphemeText.ellipsize(String.join(" · ", meals), g.getFontMetrics(),
                        body.x + body.width - textX), textX, y + metrics.getAscent());
            }
            y += lineHeight;
        }
    }

    private static String label(MealWidgetView view, String slotId) {
        return view.columns().stream().filter(c -> c.slotId().equals(slotId)).findFirst()
                .map(MealWidgetView.Column::label).orElse(slotId);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
