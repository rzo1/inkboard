package dev.inkboard.calendar.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.cache.FetchState;
import dev.inkboard.calendar.cache.SubscriptionView;
import dev.inkboard.calendar.demo.CalendarDemoData;
import dev.inkboard.calendar.demo.InMemoryCalendarSource;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.refresh.CalendarSettings;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.render.DataReport;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** The three calendar widgets on the demo data: data states, selection, report for the footer, robustness. */
class CalendarWidgetsTest {

    private static final InMemoryCalendarSource DEMO = CalendarDemoData.source();

    static RenderContext ctx(Locale locale) {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, locale, CalendarDemoData.ZONE, null, null))
                .clock(Clock.fixed(CalendarDemoData.CLOCK, ZoneOffset.UTC))
                .persons(CalendarDemoData.persons())
                .build();
    }

    static JsonObject config(String json) {
        return Json.createReader(new StringReader(json)).readObject();
    }

    /**
     * Renders into a canvas with a 50 px white margin around {@code bounds}, <b>without</b> a clip: the
     * widgets must lay out within their bounds themselves (the page renderer's clip is only a safety net).
     */
    static BufferedImage render(WidgetType widget, String config, Rectangle bounds, RenderContext ctx) {
        BufferedImage image = new BufferedImage(bounds.x + bounds.width + 50, bounds.y + bounds.height + 50,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        widget.render(g, bounds, widget.configSchema().resolve(config(config)), ctx);
        g.dispose();
        return image;
    }

    static int darkPixels(BufferedImage image, Rectangle area) {
        return pixelsDarkerThan(image, area, 128);
    }

    static int pixelsDarkerThan(BufferedImage image, Rectangle area, int threshold) {
        int count = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                if ((image.getRGB(x, y) & 0xff) < threshold) {
                    count++;
                }
            }
        }
        return count;
    }

    static boolean outsideIsWhite(BufferedImage image, Rectangle bounds) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (!bounds.contains(x, y) && (image.getRGB(x, y) & 0xffffff) != 0xffffff) {
                    return false;
                }
            }
        }
        return true;
    }

    @Test
    void weekLabelsFollowTheLocale() {
        java.time.LocalDate monday = java.time.LocalDate.of(2026, 12, 7);
        assertThat(CalendarMessages.weekColumn(monday, Locale.GERMANY)).isEqualTo("Mo 7.");
        assertThat(CalendarMessages.weekColumn(monday, Locale.UK)).isEqualTo("Mon 7");
        assertThat(CalendarMessages.dayMonth(monday, Locale.GERMANY)).isEqualTo("07.12.");
        assertThat(CalendarMessages.dayMonth(monday, Locale.UK)).isEqualTo("7 Dec");
    }

    @Test
    void agendaDrawsEventsInsideItsBoundsAndReportsTheDataTime() {
        RenderContext ctx = ctx(Locale.GERMANY);
        Rectangle bounds = new Rectangle(50, 50, 1000, 700);

        BufferedImage image = render(new AgendaWidget(DEMO), "{}", bounds, ctx);

        assertThat(darkPixels(image, bounds)).isGreaterThan(5000);
        assertThat(outsideIsWhite(image, bounds)).isTrue();
        assertThat(ctx.dataReports()).singleElement().satisfies(report -> {
            assertThat(report.sourceId()).isEqualTo(CalendarWidget.SOURCE_ID);
            assertThat(report.dataTime()).isEqualTo(CalendarDemoData.CLOCK.minus(Duration.ofMinutes(20)));
            assertThat(report.expectedMaxAge()).isEqualTo(Duration.ofMinutes(60));
        });
        assertThat(ctx.staleData()).isEmpty();
    }

    @Test
    void theOldestCalendarDecidesTheStaleMarkerAndFailingCalendarsAreNamed() {
        RenderContext ctx = ctx(Locale.GERMANY);
        Rectangle bounds = new Rectangle(50, 50, 1000, 700);

        BufferedImage image = render(new AgendaWidget(CalendarDemoData.source(true)), "{}", bounds, ctx);

        assertThat(darkPixels(image, bounds)).isGreaterThan(5000);
        assertThat(ctx.staleData()).extracting(DataReport::sourceId).containsExactly(CalendarWidget.SOURCE_ID);
        assertThat(ctx.dataReports().getFirst().dataTime()).isEqualTo(CalendarDemoData.CLOCK.minus(Duration.ofHours(5)));
        // the warning line at the bottom of the widget
        Rectangle bottomLine = new Rectangle(bounds.x, bounds.y + bounds.height - 30, 400, 30);
        assertThat(darkPixels(image, bottomLine)).isGreaterThan(50);
    }

    /** The longest vertical run of non-white pixels in column {@code x} between {@code top} and {@code bottom}. */
    static int longestRun(BufferedImage image, int x, int top, int bottom) {
        int longest = 0;
        int run = 0;
        for (int y = top; y < bottom; y++) {
            run = (image.getRGB(x, y) & 0xff) < 250 ? run + 1 : 0;
            longest = Math.max(longest, run);
        }
        return longest;
    }

    /** Number of vertical non-white runs of at least {@code minLength} px in column x (one per event's tone bar). */
    static int runs(BufferedImage image, int x, int top, int bottom, int minLength) {
        int count = 0;
        int run = 0;
        for (int y = top; y <= bottom; y++) {
            boolean dark = y < bottom && (image.getRGB(x, y) & 0xff) < 250;
            if (dark) {
                run++;
            } else {
                count += run >= minLength ? 1 : 0;
                run = 0;
            }
        }
        return count;
    }

    /** Whether some row of {@code area} is dark across its whole width (the today heading's rule). */
    static boolean hasFullWidthRule(BufferedImage image, Rectangle area) {
        for (int y = area.y; y < area.y + area.height; y++) {
            boolean dark = true;
            for (int x = area.x; x < area.x + area.width && dark; x++) {
                dark = (image.getRGB(x, y) & 0xff) < 128;
            }
            if (dark) {
                return true;
            }
        }
        return false;
    }

    @Test
    void todayAtMinimumHeightShowsTheNextEventInsteadOfOnlyTheHeading() {
        // 2 of 16 grid rows on the reference device (content 1072 x 1412), minus the renderer's 8 px gaps
        int height = Math.floorDiv(2 * 1412, 16) - 16;
        TodayWidget widget = new TodayWidget(DEMO);
        assertThat(widget.minSize().h()).isEqualTo(2);
        for (Locale locale : List.of(Locale.GERMANY, Locale.UK)) {
            for (int columns : new int[] {3, 6, 12}) {
                Rectangle bounds = new Rectangle(50, 50, Math.floorDiv(columns * 1072, 12) - 16, height);
                BufferedImage image = render(widget, "{\"showLocation\":true}", bounds, ctx(locale));
                assertThat(outsideIsWhite(image, bounds)).isTrue();
                // the heading goes when it leaves room for fewer than two events: at 2 rows on every width
                assertThat(hasFullWidthRule(image, bounds)).as("heading rule %s %d", locale, columns).isFalse();
                // event rows with their tone bars on the left: the first one and the next one
                assertThat(longestRun(image, bounds.x + 3, bounds.y, bounds.y + bounds.height))
                        .as("tone bar of the first event %s %d", locale, columns).isGreaterThanOrEqualTo(24);
                assertThat(runs(image, bounds.x + 3, bounds.y, bounds.y + bounds.height, 20))
                        .as("event rows %s %d", locale, columns).isGreaterThanOrEqualTo(2);
            }
        }
        // the default height keeps the date heading with its rule
        Rectangle tall = new Rectangle(50, 50, 520, Math.floorDiv(4 * 1412, 16) - 16);
        BufferedImage image = render(widget, "{}", tall, ctx(Locale.GERMANY));
        assertThat(hasFullWidthRule(image, tall)).isTrue();
        assertThat(longestRun(image, tall.x + 3, tall.y + 100, tall.y + tall.height)).isGreaterThanOrEqualTo(24);
    }

    @Test
    void allThreeWidgetsRenderInEveryLanguageAndManySizesWithoutLeavingTheirBounds() {
        List<WidgetType> widgets = List.of(new AgendaWidget(DEMO), new TodayWidget(DEMO), new WeekWidget(DEMO));
        int[][] sizes = {{90, 60}, {178, 89}, {268, 178}, {268, 241}, {357, 267}, {536, 120}, {536, 482},
                {1072, 482}, {357, 1300}, {1072, 1400}};
        for (Locale locale : List.of(Locale.GERMANY, Locale.UK)) {
            for (WidgetType widget : widgets) {
                for (int[] size : sizes) {
                    Rectangle bounds = new Rectangle(50, 50, size[0], size[1]);
                    BufferedImage image = render(widget, "{\"showLocation\":true}", bounds, ctx(locale));
                    assertThat(outsideIsWhite(image, bounds)).as("%s %s %s", widget.id(), locale, size[0] + "x"
                            + size[1]).isTrue();
                    assertThat(darkPixels(image, bounds)).as("%s %s", widget.id(), size[0] + "x" + size[1])
                            .isPositive();
                }
            }
        }
    }

    @Test
    void longTitlesWithUmlautsAreWrappedOrCutWithAnEllipsisWithinTheWidth() {
        assertThat(BundledFonts.get().regular(20).canDisplayUpTo("ÄÖÜäöüß–…·")).isEqualTo(-1);
        BufferedImage scratch = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = scratch.createGraphics();
        FontMetrics metrics = g.getFontMetrics(BundledFonts.get().regular(28));
        String title = "Elternabend und Jahreshauptversammlung des Fördervereins der Grundschule am Märchenwald – "
                + "bitte pünktlich, es gibt Glühwein und Brötchen";

        List<String> lines = EntryRows.titleLines(title, metrics, 300, 2);

        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).endsWith("…");
        assertThat(lines).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(300));
        assertThat(lines.getFirst()).startsWith("Elternabend");
        assertThat(EntryRows.titleLines("Größe prüfen", metrics, 300, 2)).containsExactly("Größe prüfen");
        // a single word longer than the line is hyphenated, not lost
        List<String> broken = EntryRows.titleLines("Donaudampfschifffahrtsgesellschaftskapitänsmütze", metrics, 120, 20);
        assertThat(broken).hasSizeGreaterThan(1);
        assertThat(broken.subList(0, broken.size() - 1)).allSatisfy(line -> assertThat(line).endsWith("-"));
        assertThat(String.join("", broken.stream().map(line -> line.endsWith("-")
                ? line.substring(0, line.length() - 1) : line).toList()))
                .isEqualTo("Donaudampfschifffahrtsgesellschaftskapitänsmütze");
        assertThat(broken).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(120));
        // words that fit are never split: "Weihnachtsfeier Büro" in a narrow column
        int narrow = metrics.stringWidth("Weihnachtsfeier") + 2;
        assertThat(EntryRows.titleLines("Weihnachtsfeier Büro", metrics, narrow, 2))
                .containsExactly("Weihnachtsfeier", "Büro");
        // a cut last line gets an ellipsis, not a hyphen
        assertThat(EntryRows.titleLines("Weihnachtsmarktbesuch", metrics, metrics.stringWidth("Weihnachtsm") + 2, 1)
                .getFirst()).endsWith("…").doesNotContain("-");
        g.dispose();
    }

    @Test
    void theTwoPersonsMarkersLookDifferentInTheAgenda() {
        Rectangle bounds = new Rectangle(0, 0, 900, 300);
        String onlyAnna = "{\"persons\":[\"1\"],\"includeShared\":false,\"daysAhead\":1}";
        String onlyBen = "{\"persons\":[\"2\"],\"includeShared\":false,\"daysAhead\":3}";

        BufferedImage anna = render(new AgendaWidget(DEMO), onlyAnna, bounds, ctx(Locale.GERMANY));
        BufferedImage ben = render(new AgendaWidget(DEMO), onlyBen, bounds, ctx(Locale.GERMANY));

        // the marker column of the first event row: Anna's badge is darker (tone 3) than Ben's (tone 9)
        Rectangle marker = markerOfFirstRow(anna);
        Rectangle markerBen = markerOfFirstRow(ben);
        assertThat(meanGray(anna, marker) + 30).isLessThan(meanGray(ben, markerBen));
    }

    /** First row after the heading: the badge sits right of the 6 px tone bar (+10 px gap). */
    private static Rectangle markerOfFirstRow(BufferedImage image) {
        int x = 6 + 10 + 4;
        for (int y = 60; y < image.getHeight() - 20; y++) {
            if ((image.getRGB(x + 10, y) & 0xff) < 200) {
                return new Rectangle(x + 4, y + 4, 16, 16);
            }
        }
        throw new AssertionError("No marker found");
    }

    private static double meanGray(BufferedImage image, Rectangle area) {
        long sum = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                sum += image.getRGB(x, y) & 0xff;
            }
        }
        return sum / (double) (area.width * area.height);
    }

    @Test
    void withoutSubscriptionsOrDataTheWidgetsShowANoticeInsteadOfFailing() {
        Rectangle bounds = new Rectangle(50, 50, 600, 300);
        for (WidgetType widget : List.of(new AgendaWidget(new InMemoryCalendarSource(List.of(), List.of())),
                new TodayWidget(new InMemoryCalendarSource(List.of(view(1, PersonRef.SHARED, FetchState.NONE)),
                        List.of())),
                new WeekWidget(new InMemoryCalendarSource(List.of(view(1, PersonRef.SHARED, failedOnce())),
                        List.of())))) {
            RenderContext ctx = ctx(Locale.GERMANY);
            BufferedImage image = render(widget, "{}", bounds, ctx);
            // frame of the notice box near the left edge (M9 D: the info box of "no calendars" / "loading" has a
            // solid middle-gray frame, the error box of a failed fetch a dashed dark one)
            assertThat(pixelsDarkerThan(image, new Rectangle(bounds.x, bounds.y, 8, bounds.height), 200))
                    .as(widget.id()).isGreaterThan(100);
            assertThat(ctx.dataReports()).as("no data, nothing to report").isEmpty();
        }
    }

    @Test
    void selectionCombinesCalendarsPersonsAndShared() {
        SubscriptionView anna = view(1, PersonRef.of(1), FetchState.NONE);
        SubscriptionView ben = view(2, PersonRef.of(2), FetchState.NONE);
        SubscriptionView family = view(3, PersonRef.SHARED, FetchState.NONE);
        SubscriptionView disabled = new SubscriptionView(4, "Aus", PersonRef.of(1), 5, false, 30, 0, FetchState.NONE);
        List<SubscriptionView> all = List.of(anna, ben, family, disabled);

        assertThat(CalendarWidget.select(all, config("{\"calendars\":[],\"persons\":[],\"includeShared\":true}")))
                .containsExactly(anna, ben, family);
        assertThat(CalendarWidget.select(all, config("{\"calendars\":[],\"persons\":[\"2\"],\"includeShared\":true}")))
                .containsExactly(ben, family);
        assertThat(CalendarWidget.select(all, config("{\"calendars\":[],\"persons\":[\"2\"],\"includeShared\":false}")))
                .containsExactly(ben);
        assertThat(CalendarWidget.select(all, config("{\"calendars\":[\"1\",\"3\",\"4\"],\"persons\":[],"
                + "\"includeShared\":true}"))).containsExactly(anna, family);
        // a deleted person's id selects nothing (their calendars are shared now)
        assertThat(CalendarWidget.select(all, config("{\"calendars\":[],\"persons\":[\"99\"],\"includeShared\":false}")))
                .isEmpty();
    }

    @Test
    void theHouseholdIsAChoiceOfThePersonFilter() {
        SubscriptionView anna = view(1, PersonRef.of(1), FetchState.NONE);
        SubscriptionView ben = view(2, PersonRef.of(2), FetchState.NONE);
        SubscriptionView family = view(3, PersonRef.SHARED, FetchState.NONE);
        List<SubscriptionView> all = List.of(anna, ben, family);

        // M9 D: "shared" alone shows only the household calendars, whatever includeShared says
        assertThat(CalendarWidget.select(all, config("{\"persons\":[\"shared\"],\"includeShared\":false}")))
                .containsExactly(family);
        assertThat(CalendarWidget.select(all, config("{\"persons\":[\"shared\"]}"))).containsExactly(family);
        assertThat(CalendarWidget.select(all, config("{\"persons\":[\"shared\",\"1\"],\"includeShared\":false}")))
                .containsExactly(anna, family);
        AgendaWidget widget = new AgendaWidget(DEMO);
        assertThat(widget.configSchema().validate(config("{\"persons\":[\"shared\"]}"))).isEmpty();
        assertThat(widget.configSchema().field("persons").orElseThrow().allowShared()).isTrue();
    }

    @Test
    void theConfigFormOffersTheSubscriptionsAndKeepsDeletedChoices() {
        AgendaWidget widget = new AgendaWidget(DEMO);

        JsonObject schema = widget.configSchema().toJson();
        JsonObject resolved = widget.configSchema().resolve(config("{\"calendars\":[\"2\",\"77\"]}"));

        assertThat(schema.toString()).contains("\"value\":\"1\"", "Anna (SOGo)", "\"type\":\"multi-person\"");
        // "77" was deleted: kept, so it matches nothing instead of the selection becoming "all calendars"
        assertThat(resolved.getJsonArray("calendars").getString(0)).isEqualTo("2");
        assertThat(resolved.getJsonArray("calendars")).hasSize(2);
        assertThat(resolved.getInt("daysAhead")).isEqualTo(7);
    }

    @Test
    void weekUsesColumnsWhenWideAndRowsWhenTall() {
        RenderContext ctx = ctx(Locale.GERMANY);
        assertThat(WeekWidget.columns(new Rectangle(0, 0, 1072, 480), ctx)).isTrue();
        assertThat(WeekWidget.columns(new Rectangle(0, 0, 536, 900), ctx)).isFalse();
        assertThat(WeekWidget.columns(new Rectangle(0, 0, 600, 500), ctx)).isFalse();
    }

    @Test
    void weekShowsTheCurrentWeekByDefaultAndTheNextSevenDaysOnRequest() {
        WeekWidget widget = new WeekWidget(DEMO);
        RenderContext ctx = ctx(Locale.GERMANY);
        java.time.LocalDate today = ctx.today();

        JsonObject defaults = widget.configSchema().resolve(config("{}"));
        JsonObject upcoming = widget.configSchema().resolve(config("{\"range\":\"next7Days\"}"));

        assertThat(defaults.getString("range")).isEqualTo(WeekWidget.RANGE_CURRENT_WEEK);
        assertThat(widget.days(defaults, ctx).first().getDayOfWeek()).isEqualTo(java.time.DayOfWeek.MONDAY);
        assertThat(widget.days(upcoming, ctx).first()).isEqualTo(today);
        assertThat(widget.days(upcoming, ctx).last()).isEqualTo(today.plusDays(6));
        BufferedImage image = render(widget, "{\"range\":\"next7Days\"}", new Rectangle(0, 0, 1072, 480), ctx);
        assertThat(image).isNotNull();
    }

    @Test
    void renderingIsDeterministic() {
        Rectangle bounds = new Rectangle(0, 0, 1072, 600);
        for (WidgetType widget : List.of(new AgendaWidget(DEMO), new TodayWidget(DEMO), new WeekWidget(DEMO))) {
            BufferedImage a = render(widget, "{}", bounds, ctx(Locale.GERMANY));
            BufferedImage b = render(widget, "{}", bounds, ctx(Locale.GERMANY));
            for (int y = 0; y < a.getHeight(); y += 3) {
                for (int x = 0; x < a.getWidth(); x += 3) {
                    assertThat(a.getRGB(x, y)).isEqualTo(b.getRGB(x, y));
                }
            }
        }
    }

    @Test
    void theDemoDataHasRecurringAllDayAndMultiDayEvents() {
        ExpansionWindow window = CalendarSettings.window(CalendarDemoData.CLOCK, CalendarDemoData.ZONE);
        List<CalendarEvent> events = DEMO.events(List.of(1L, 2L, 3L), window.from(),
                window.to(), CalendarDemoData.ZONE);
        assertThat(events).filteredOn(e -> e.title().equals("Yoga")).extracting(e -> e.startDate().toString())
                .contains("2026-12-07", "2026-12-21").doesNotContain("2026-12-14");
        assertThat(events).filteredOn(CalendarEvent::allDay).extracting(CalendarEvent::title)
                .contains("Gelber Sack", "Geburtstag Oma Müller", "Klassenfahrt Jugendherberge Überlingen");
    }

    private static SubscriptionView view(long id, PersonRef owner, FetchState state) {
        return new SubscriptionView(id, "Kalender " + id, owner, 5, true, 30, 0, state);
    }

    private static FetchState failedOnce() {
        Instant at = CalendarDemoData.CLOCK.minusSeconds(60);
        return new FetchState(null, null, at, null, at, "Connection refused", "CONNECT", 1, null, null, 0, 0,
                List.of());
    }
}
