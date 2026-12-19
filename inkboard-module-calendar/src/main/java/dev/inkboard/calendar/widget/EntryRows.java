package dev.inkboard.calendar.widget;

import dev.inkboard.calendar.agenda.AgendaEntry;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Vertical list of day headings and event rows (agenda and today widgets): tone bar, person marker,
 * time column, title (wrapped to a few lines, long titles end with an ellipsis), optional location.
 * What does not fit is counted in a final "+ N weitere" line.
 */
final class EntryRows {

    /** A line of the list. */
    sealed interface Row permits Heading, Entry {
    }

    record Heading(String text) implements Row {
    }

    record Entry(AgendaEntry entry) implements Row {
    }

    /**
     * @param fontSize   text size on the reference device
     * @param titleLines most lines of a title
     */
    record Style(double fontSize, int titleLines, boolean showLocation) {
    }

    private EntryRows() {
    }

    /**
     * How many entries (not headings) {@link #paint} would draw in {@code area}; 0 means the list would
     * show at most the "+ N" line.
     */
    static int entriesThatFit(Graphics2D g, Rectangle area, RenderContext ctx, List<Row> rows, int hiddenBefore,
            CalendarWidget.Painter painter, Style style) {
        return paint(g, area, ctx, rows, hiddenBefore, painter, style, false)[1];
    }

    /**
     * @param hiddenBefore entries already cut by the item limit, added to the "+ N" count
     * @return the y below the last painted row
     */
    static int paint(Graphics2D g, Rectangle area, RenderContext ctx, List<Row> rows, int hiddenBefore,
            CalendarWidget.Painter painter, Style style) {
        return paint(g, area, ctx, rows, hiddenBefore, painter, style, true)[0];
    }

    /** Lays out and, with {@code draw}, paints; returns {y below the last row, entries shown}. */
    private static int[] paint(Graphics2D g, Rectangle area, RenderContext ctx, List<Row> rows, int hiddenBefore,
            CalendarWidget.Painter painter, Style style, boolean draw) {
        Locale locale = ctx.locale();
        Font regular = ctx.fonts().regular(ctx.px(style.fontSize()));
        Font bold = ctx.fonts().bold(ctx.px(style.fontSize()));
        FontMetrics regularMetrics = g.getFontMetrics(regular);
        FontMetrics boldMetrics = g.getFontMetrics(bold);
        int lineHeight = Math.max(regularMetrics.getHeight(), boldMetrics.getHeight());
        int gap = ctx.px(style.fontSize() * 0.25);
        int barWidth = ctx.px(6);
        int markerSize = Math.min(lineHeight, ctx.px(style.fontSize() * 1.1));
        int clockWidth = TextPainter.width(boldMetrics, "–00:00");
        int timeWidth = Math.max(TextPainter.width(boldMetrics, CalendarMessages.get(locale, "allDay")), clockWidth);
        int markerPart = barWidth + ctx.px(10) + (painter.showMarker() ? markerSize + ctx.px(10) : 0);
        // narrow widgets: the time column only as wide as a time, all-day events get the short label there
        boolean compactAllDay = timeWidth > clockWidth
                && area.width - (markerPart + timeWidth + ctx.px(14)) < area.width * 0.55;
        if (compactAllDay) {
            timeWidth = clockWidth;
        }
        int textLeftOffset = markerPart + timeWidth + ctx.px(14);
        int titleWidth = Math.max(1, area.width - textLeftOffset);

        // layout pass: lines of every row
        List<List<String>> titles = new ArrayList<>();
        List<Integer> heights = new ArrayList<>();
        for (Row row : rows) {
            if (row instanceof Entry entry) {
                List<String> lines = titleLines(CalendarWidget.title(entry.entry().event()), regularMetrics,
                        titleWidth, style.titleLines(), locale);
                titles.add(lines);
                heights.add(lineHeight * lines.size() + gap);
            } else {
                titles.add(List.of());
                heights.add(lineHeight + gap * 2);
            }
        }
        int entriesTotal = (int) rows.stream().filter(row -> row instanceof Entry).count();
        // without room for a title next to the bar, marker and time, an entry would leave the area
        int fit = area.width - textLeftOffset < TextPainter.width(regularMetrics, "Ab…") ? 0 : rows.size();
        while (fit > 0) {
            int used = 0;
            for (int i = 0; i < fit; i++) {
                used += heights.get(i);
            }
            int shownEntries = (int) rows.subList(0, fit).stream().filter(row -> row instanceof Entry).count();
            boolean more = shownEntries < entriesTotal || hiddenBefore > 0;
            if (used + (more ? lineHeight : 0) <= area.height) {
                break;
            }
            fit--;
        }
        while (fit > 0 && rows.get(fit - 1) instanceof Heading) {
            fit--; // no heading without entries below it
        }
        int shownEntries = (int) rows.subList(0, fit).stream().filter(row -> row instanceof Entry).count();
        int hidden = entriesTotal - shownEntries + hiddenBefore;
        if (!draw) {
            return new int[] {area.y, shownEntries};
        }

        int y = area.y;
        for (int i = 0; i < fit; i++) {
            Row row = rows.get(i);
            if (row instanceof Heading heading) {
                y += i == 0 ? 0 : gap;
                g.setFont(bold);
                g.setColor(ctx.palette().black());
                TextPainter.drawString(g, TextPainter.ellipsize(heading.text(), boldMetrics, area.width), area.x,
                        y + boldMetrics.getAscent());
                y += lineHeight;
                g.setColor(ctx.palette().medium());
                g.fillRect(area.x, y, area.width, Math.max(1, ctx.px(2)));
                y += gap;
                continue;
            }
            AgendaEntry entry = ((Entry) row).entry();
            List<String> lines = titles.get(i);
            int rowHeight = lineHeight * lines.size();
            int x = area.x;
            painter.toneBar(g, entry.event(), x, y + ctx.px(2), barWidth, rowHeight - ctx.px(4));
            x += barWidth + ctx.px(10);
            if (painter.showMarker()) {
                painter.marker(g, entry.event(), x, y + (lineHeight - markerSize) / 2, markerSize);
                x += markerSize + ctx.px(10);
            }
            String time = CalendarWidget.time(entry, locale);
            if (compactAllDay && CalendarWidget.isAllDayLabel(entry)) {
                // short label in the regular weight, shrunk to the column if needed
                String label = CalendarMessages.get(locale, "allDay.short");
                g.setFont(TextPainter.fit(g, regular, label, timeWidth, regular.getSize2D(), ctx.px(14)));
                g.setColor(ctx.palette().dark());
                TextPainter.drawString(g, TextPainter.shorten(label, g.getFontMetrics(), timeWidth), x,
                        y + boldMetrics.getAscent());
            } else {
                g.setFont(bold);
                g.setColor(ctx.palette().black());
                TextPainter.drawString(g, time, x, y + boldMetrics.getAscent());
            }
            x += timeWidth + ctx.px(14);
            g.setFont(regular);
            for (int line = 0; line < lines.size(); line++) {
                g.setColor(ctx.palette().black());
                String text = lines.get(line);
                int baseline = y + line * lineHeight + regularMetrics.getAscent();
                TextPainter.drawString(g, text, x, baseline);
                if (line == lines.size() - 1 && style.showLocation() && !entry.event().location().isBlank()) {
                    int used = TextPainter.width(regularMetrics, text);
                    int room = titleWidth - used - TextPainter.width(regularMetrics, " · ");
                    if (room > TextPainter.width(regularMetrics, "Abc…")) {
                        g.setColor(ctx.palette().dark());
                        TextPainter.drawString(g, " · " + TextPainter.ellipsize(entry.event().location().strip(),
                                regularMetrics, room), x + used, baseline);
                    }
                }
            }
            y += rowHeight + gap;
        }
        if (hidden > 0) {
            g.setFont(regular);
            g.setColor(ctx.palette().dark());
            String more = CalendarMessages.get(locale, "more", hidden);
            int baseline = Math.min(y, area.y + area.height - lineHeight) + regularMetrics.getAscent();
            TextPainter.drawString(g, TextPainter.ellipsize(more, regularMetrics, area.width), area.x, baseline);
            y += lineHeight;
        }
        return new int[] {y, shownEntries};
    }

    /**
     * Up to {@code max} lines, wrapped at word boundaries; a word too long for a line is hyphenated in the
     * target's language ("Weihnachts-" / "feier"); the last line ends with an ellipsis if the title is longer.
     */
    static List<String> titleLines(String title, FontMetrics metrics, int width, int max) {
        return titleLines(title, metrics, width, max, Locale.GERMAN);
    }

    static List<String> titleLines(String title, FontMetrics metrics, int width, int max, Locale locale) {
        List<String> wrapped = TextPainter.wrap(title, metrics, width, locale);
        if (wrapped.size() <= max) {
            return wrapped;
        }
        List<String> lines = new ArrayList<>(wrapped.subList(0, max));
        // "Weihnachts…" instead of "Weihnachts-…", "vergessen…" instead of "vergessen.…"
        lines.set(max - 1, TextPainter.truncated(lines.get(max - 1), metrics, width));
        return lines;
    }
}
