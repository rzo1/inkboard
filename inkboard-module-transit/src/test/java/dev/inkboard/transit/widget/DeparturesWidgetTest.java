package dev.inkboard.transit.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.render.GrayPalette;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.transit.commute.CommuteBoard;
import dev.inkboard.transit.commute.CommuteView;
import dev.inkboard.transit.commute.LeaveInfo;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.demo.DemoTransitSource;
import dev.inkboard.transit.demo.TransitDemoData;
import dev.inkboard.transit.demo.TransitDemoData.Scenario;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The departures widget on the fixed Lauffen demo data: content, states, bounds, determinism, grays. */
class DeparturesWidgetTest {

    static final Person ANNA = new Person(1, "Anna", "AN", new PersonMarker(3, PersonMarker.Style.SOLID), 0, true);
    static final Person BEN = new Person(2, "Ben", "BE", new PersonMarker(9, PersonMarker.Style.SOLID), 1, true);

    static RenderContext ctx(Locale locale, Instant now) {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, locale, TransitDemoData.ZONE, null, null))
                .clock(Clock.fixed(now, ZoneOffset.UTC)).persons(List.of(ANNA, BEN)).build();
    }

    static JsonObject config(String json) {
        return Json.createReader(new StringReader(json)).readObject();
    }

    static BufferedImage render(DeparturesWidget widget, String config, Rectangle bounds, RenderContext ctx) {
        BufferedImage image = new BufferedImage(bounds.x + bounds.width + 40, bounds.y + bounds.height + 40,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        // no clip: whatever the widget paints outside its bounds shows up in outsideIsWhite
        widget.render(g, bounds, widget.configSchema().resolve(config(config)), ctx);
        g.dispose();
        return image;
    }

    static int darkPixels(BufferedImage image, Rectangle area) {
        int count = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                if ((image.getRGB(x, y) & 0xff) < 128) {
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
    void morningBoardsShowRowsInsideTheBoundsAndReportTheDataTime() {
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        Rectangle bounds = new Rectangle(40, 40, 1000, 900);
        RenderContext ctx = ctx(Locale.GERMANY, TransitDemoData.MORNING);

        BufferedImage image = render(widget, "{}", bounds, ctx);

        assertThat(outsideIsWhite(image, bounds)).isTrue();
        assertThat(darkPixels(image, bounds)).isGreaterThan(5000);
        assertThat(ctx.dataReports()).singleElement().satisfies(report -> {
            assertThat(report.sourceId()).isEqualTo(DeparturesWidget.SOURCE_ID);
            assertThat(report.dataTime()).isEqualTo(TransitDemoData.MORNING.minusSeconds(30));
        });
        assertThat(ctx.staleData()).isEmpty();
    }

    @Test
    void theBoardsContainDelayCancellationPlatformChangeAndLeaveTimes() {
        DemoTransitSource source = TransitDemoData.source(Scenario.FRESH);
        Map<Long, CommuteView> views = new java.util.HashMap<>();
        for (CommuteRecord commute : source.commutes()) {
            views.put(commute.id(), source.view(commute, TransitDemoData.ZONE, TransitDemoData.MORNING));
        }
        List<CommuteBoard.Row> anna = ((CommuteView.Board) views.get(1L)).rows();
        List<CommuteBoard.Row> ben = ((CommuteView.Board) views.get(2L)).rows();
        List<CommuteBoard.Row> bus = ((CommuteView.Board) views.get(3L)).rows();

        // Anna, 8 min walk at 06:32: MEX12 06:51 +3 -> 06:54 - 8 - 06:32 = 14 min; MEX18 07:16 now platform 1
        assertThat(anna).extracting(r -> r.departure().lineNumber()).containsExactly("MEX12", "MEX18", "MEX12");
        assertThat(anna.get(0).leave()).isEqualTo(new LeaveInfo(LeaveInfo.Status.LEAVE_IN, 14));
        assertThat(anna.get(1).departure().platformChanged()).isTrue();
        // Ben: MEX12 06:40 cancelled stays on the board; MEX18 06:40 +5 -> 06:45 - 8 - 06:32 = 5 min
        assertThat(ben.get(0).leave().status()).isEqualTo(LeaveInfo.Status.CANCELLED);
        assertThat(ben.get(1).leave()).isEqualTo(new LeaveInfo(LeaveInfo.Status.LEAVE_IN, 5));
        // bus 06:37 with 4 min walk at 06:32: leave in 1 min; bus 652 is filtered out
        assertThat(bus).extracting(r -> r.departure().lineNumber()).containsExactly("664", "664");
        assertThat(bus.get(0).leave()).isEqualTo(new LeaveInfo(LeaveInfo.Status.LEAVE_IN, 1));

        assertThat(DeparturesWidget.leave(ben.get(0).leave(), Locale.GERMANY)).isEqualTo("fällt aus");
        // attribution: localized prefix, provider and licence verbatim
        assertThat(DeparturesWidget.attribution(dev.inkboard.transit.provider.Attributions.EFA_BW, Locale.ENGLISH))
                .isEqualTo("Data: NVBW / EFA-BW, dl-de/by-2-0");
        assertThat(DeparturesWidget.attribution(dev.inkboard.transit.provider.Attributions.EFA_BW, Locale.GERMANY))
                .isEqualTo("Daten: NVBW / EFA-BW, dl-de/by-2-0");
        assertThat(DeparturesWidget.attribution(dev.inkboard.transit.provider.Attributions.DB_OPENBOARDS,
                Locale.ENGLISH)).isEqualTo("Data: DB InfraGO AG");
        assertThat(DeparturesWidget.leave(ben.get(1).leave(), Locale.ENGLISH)).isEqualTo("in 5 min");
        assertThat(DeparturesWidget.leave(new LeaveInfo(LeaveInfo.Status.LEAVE_IN, 0), Locale.GERMANY))
                .isEqualTo("jetzt los");
    }

    @Test
    void renderingIsDeterministicAndUsesAtMostSixteenGraysAfterQuantizing() {
        for (Scenario scenario : Scenario.values()) {
            for (String style : List.of("compact", "large")) {
                DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(scenario));
                Rectangle bounds = new Rectangle(20, 20, 700, 600);
                String config = "{\"style\":\"" + style + "\"}";
                BufferedImage a = render(widget, config, bounds, ctx(Locale.GERMANY, TransitDemoData.MORNING));
                BufferedImage b = render(widget, config, bounds, ctx(Locale.GERMANY, TransitDemoData.MORNING));
                GrayPalette palette = new GrayPalette(16);
                Set<Integer> grays = new HashSet<>();
                for (int y = 0; y < a.getHeight(); y++) {
                    for (int x = 0; x < a.getWidth(); x++) {
                        assertThat(a.getRGB(x, y)).as(scenario + "/" + style + " at " + x + "," + y)
                                .isEqualTo(b.getRGB(x, y));
                        int rgb = a.getRGB(x, y);
                        int r = (rgb >> 16) & 0xff;
                        int g = (rgb >> 8) & 0xff;
                        int bl = rgb & 0xff;
                        assertThat(r == g && g == bl).as("gray pixel").isTrue();
                        grays.add(palette.nearest(r));
                    }
                }
                assertThat(grays.size()).isLessThanOrEqualTo(16);
                assertThat(outsideIsWhite(a, bounds)).as(scenario + "/" + style).isTrue();
            }
        }
    }

    @Test
    void outsideTheWindowsTheWidgetShowsNextLinesOrStaysEmpty() {
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        Rectangle bounds = new Rectangle(20, 20, 800, 400);
        RenderContext ctx = ctx(Locale.GERMANY, TransitDemoData.LATE_MORNING);

        BufferedImage next = render(widget, "{}", bounds, ctx);
        BufferedImage empty = render(widget, "{\"outside\":\"empty\"}", bounds, ctx);

        assertThat(darkPixels(next, bounds)).isGreaterThan(500);
        assertThat(darkPixels(empty, bounds)).isZero();
        assertThat(ctx.dataReports()).as("nothing fetched outside windows, nothing reported").isEmpty();
        // Ben's lunch window is next: Mo 12:30
        CommuteView ben = TransitDemoData.source(Scenario.FRESH).view(TransitDemoData.commutes().get(1),
                TransitDemoData.ZONE, TransitDemoData.LATE_MORNING);
        assertThat(((CommuteView.Inactive) ben).nextWindowStart()).hasValueSatisfying(
                start -> assertThat(start.toLocalTime()).hasToString("12:30"));
    }

    @Test
    void inTheLeadTimeTheBoardStaysHiddenUnlessConfiguredOtherwise() {
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        Rectangle bounds = new Rectangle(20, 20, 800, 600);
        // 06:10: Anna's window starts 06:15 (lead 10 min), Bus 664 is active since 06:00
        Instant leadTime = TransitDemoData.DAY.atTime(6, 10).atZone(TransitDemoData.ZONE).toInstant();
        String annaOnly = "{\"commutes\":[\"1\"]}";

        RenderContext hidden = ctx(Locale.GERMANY, leadTime);
        BufferedImage next = render(widget, annaOnly, bounds, hidden);
        RenderContext shown = ctx(Locale.GERMANY, leadTime);
        BufferedImage board = render(widget, "{\"commutes\":[\"1\"],\"showInLeadTime\":true}", bounds, shown);

        assertThat(hidden.dataReports()).isEmpty();
        assertThat(shown.dataReports()).hasSize(1);
        assertThat(darkPixels(next, bounds)).isPositive().isLessThan(darkPixels(board, bounds));
    }

    @Test
    void aProviderFailureWithoutDataIsAnErrorBoxAndOldDataIsMarkedStale() {
        Rectangle bounds = new Rectangle(20, 20, 800, 700);
        RenderContext down = ctx(Locale.GERMANY, TransitDemoData.MORNING);
        BufferedImage error = render(new DeparturesWidget(TransitDemoData.source(Scenario.DOWN)), "{}", bounds, down);
        assertThat(darkPixels(error, bounds)).isGreaterThan(1000);
        assertThat(down.dataReports()).isEmpty();

        RenderContext stale = ctx(Locale.GERMANY, TransitDemoData.MORNING);
        render(new DeparturesWidget(TransitDemoData.source(Scenario.STALE)), "{}", bounds, stale);
        assertThat(stale.staleData()).singleElement()
                .satisfies(report -> assertThat(report.sourceId()).isEqualTo(DeparturesWidget.SOURCE_ID));
    }

    @Test
    void tinyWidgetsDoNotOverflowOrFail() {
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        for (Rectangle bounds : List.of(new Rectangle(10, 10, 120, 40), new Rectangle(10, 10, 300, 90),
                new Rectangle(10, 10, 1050, 60))) {
            for (String config : List.of("{}", "{\"style\":\"large\",\"maxRows\":20}")) {
                BufferedImage image = render(widget, config, bounds, ctx(Locale.ENGLISH, TransitDemoData.MORNING));
                assertThat(outsideIsWhite(image, bounds)).as(bounds + " " + config).isTrue();
            }
        }
    }

    @Test
    void selectionCombinesCommutesPersonsAndShared() {
        List<CommuteRecord> all = TransitDemoData.commutes();
        assertThat(DeparturesWidget.select(all, config("{}"))).extracting(CommuteRecord::id).containsExactly(1L, 2L,
                3L);
        assertThat(DeparturesWidget.select(all, config("{\"persons\":[\"2\"]}"))).extracting(CommuteRecord::id)
                .containsExactly(2L, 3L);
        assertThat(DeparturesWidget.select(all, config("{\"persons\":[\"2\"],\"includeShared\":false}")))
                .extracting(CommuteRecord::id).containsExactly(2L);
        assertThat(DeparturesWidget.select(all, config("{\"commutes\":[\"1\",\"99\"]}")))
                .extracting(CommuteRecord::id).containsExactly(1L);
    }

    @Test
    void theHouseholdIsAChoiceOfThePersonFilter() {
        List<CommuteRecord> all = TransitDemoData.commutes(); // 1 Anna, 2 Ben, 3 the shared bus
        // M9 D: "shared" alone shows only the household's commutes, whatever includeShared says
        assertThat(DeparturesWidget.select(all, config("{\"persons\":[\"shared\"],\"includeShared\":false}")))
                .extracting(CommuteRecord::id).containsExactly(3L);
        assertThat(DeparturesWidget.select(all, config("{\"persons\":[\"shared\"]}")))
                .extracting(CommuteRecord::id).containsExactly(3L);
        assertThat(DeparturesWidget.select(all, config("{\"persons\":[\"1\",\"shared\"],\"includeShared\":false}")))
                .extracting(CommuteRecord::id).containsExactly(1L, 3L);
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        assertThat(widget.configSchema().validate(config("{\"persons\":[\"shared\"]}"))).isEmpty();
        assertThat(widget.configSchema().field("persons").orElseThrow().allowShared()).isTrue();
    }

    @Test
    void withoutCommutesTheWidgetShowsANotice() {
        DeparturesWidget widget = new DeparturesWidget(new DemoTransitSource(List.of(), Map.of(), null));
        Rectangle bounds = new Rectangle(20, 20, 600, 300);
        BufferedImage image = render(widget, "{}", bounds, ctx(Locale.GERMANY, TransitDemoData.MORNING));
        // M9 D: "no commutes" is an info box (solid middle-gray frame), not an error
        int frame = 0;
        for (int y = bounds.y; y < bounds.y + bounds.height; y++) {
            for (int x = bounds.x; x < bounds.x + 8; x++) {
                if ((image.getRGB(x, y) & 0xff) < 200) {
                    frame++;
                }
            }
        }
        assertThat(frame).isGreaterThan(100);
    }

    @Test
    void theLineLabelIsNeverShortenedBeforeTheDestination() {
        // a narrow board (the gallery's 4-column widget): label 70 px, destination gets what is left
        DeparturesWidget.Columns narrow = DeparturesWidget.columns(340, 70, 0, 70, 60, 110, 10, 57, 30);
        assertThat(narrow.line()).isEqualTo(70);
        assertThat(narrow.platform()).isFalse();
        assertThat(narrow.delay()).isFalse();
        assertThat(narrow.direction()).isEqualTo(340 - 70 - 70 - 110 - 30);
        // with a delay: the delay column goes before the destination drops below its minimum
        DeparturesWidget.Columns delayed = DeparturesWidget.columns(340, 70, 30, 70, 60, 110, 10, 57, 30);
        assertThat(delayed.delay()).isFalse();
        assertThat(delayed.line()).isEqualTo(70);
        // wide: everything shown, no delay column without delays
        DeparturesWidget.Columns wide = DeparturesWidget.columns(1000, 70, 0, 70, 60, 110, 10, 166, 30);
        assertThat(wide.platform()).isTrue();
        assertThat(wide.delay()).isFalse();
        assertThat(wide.direction()).isEqualTo(1000 - 70 - 70 - 110 - 30 - 70);
        assertThat(DeparturesWidget.columns(1000, 70, 30, 70, 60, 110, 10, 166, 30).delay()).isTrue();
        // only without any room left is the label cut, never below its minimum
        DeparturesWidget.Columns tiny = DeparturesWidget.columns(240, 70, 0, 70, 0, 110, 10, 40, 30);
        assertThat(tiny.direction()).isZero();
        assertThat(tiny.line()).isEqualTo(30);
    }

    @Test
    void twoFailedBoardsInOneWidgetLookTheSame() {
        // the gallery's edge case: both boards down in a 12 x 4 widget; never one line and one box
        Rectangle bounds = new Rectangle(20, 20, 1056, 330);
        RenderContext down = ctx(Locale.GERMANY, TransitDemoData.MORNING);
        BufferedImage image = render(new DeparturesWidget(TransitDemoData.source(Scenario.DOWN)),
                "{\"commutes\":[\"1\",\"2\"]}", bounds, down);
        // the dashed left frames of the error boxes (x 2..8 px into the widget): vertical segments, where the
        // gaps between dashes are bridged and the board headers (marker, title, rule) separate the segments
        List<int[]> boxes = new java.util.ArrayList<>();
        int gap = 1000;
        for (int y = bounds.y; y < bounds.y + bounds.height; y++) {
            int dark = 0;
            for (int x = bounds.x + 2; x < bounds.x + 8; x++) {
                dark += (image.getRGB(x, y) & 0xff) < 160 ? 1 : 0;
            }
            if (dark >= 2) {
                if (gap > 12) {
                    boxes.add(new int[] {y, y});
                }
                boxes.getLast()[1] = y;
                gap = 0;
            } else {
                gap = Math.min(gap + 1, 1000);
            }
        }
        boxes.removeIf(box -> box[1] - box[0] < 20); // the round person markers also reach into the strip
        assertThat(boxes).as("one error box per board").hasSize(2);
        int first = boxes.get(0)[1] - boxes.get(0)[0];
        int second = boxes.get(1)[1] - boxes.get(1)[0];
        assertThat(Math.abs(first - second)).as("box heights %d and %d", first, second).isLessThanOrEqualTo(2);
    }

    // ---- showLeaveIn / showDestination (half-width boards side by side) ----------------------

    /** A 6 x 5 and a 12 x 5 widget on the 1072 x 1448 Kindle (16 rows of about 88 px, footer reserved). */
    static final List<Rectangle> HALF_AND_FULL = List.of(new Rectangle(0, 0, 536, 441),
            new Rectangle(20, 20, 1072, 441));

    static List<String> drawnTexts(DeparturesWidget widget, String config, Rectangle bounds, RenderContext ctx) {
        BufferedImage image = new BufferedImage(bounds.x + bounds.width + 40, bounds.y + bounds.height + 40,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D real = image.createGraphics();
        TextPainter.applyHints(real);
        List<String> texts = new java.util.ArrayList<>();
        Graphics2D g = new TextRecordingGraphics(real, texts);
        widget.render(g, bounds, widget.configSchema().resolve(config(config)), ctx);
        g.dispose();
        return texts;
    }

    /** Whether a drawn text is a destination of the demo departures, whole or shortened with "…". */
    static boolean isDestination(String text) {
        for (dev.inkboard.transit.model.Departure departure : TransitDemoData.departures()) {
            String destination = departure.destination();
            if (text.equals(destination) || (text.endsWith("…") && text.length() > 1
                    && destination.startsWith(text.substring(0, text.length() - 1).strip()))) {
                return true;
            }
        }
        return false;
    }

    static boolean isLeaveIn(String text) {
        return text.matches("in \\d+ min.*") || text.startsWith("jetzt los") || text.startsWith("leave now");
    }

    @Test
    void theNewRowOptionsDefaultToOnSoExistingLayoutsRenderUnchanged() {
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        JsonObject resolved = widget.configSchema().resolve(config("{}"));
        assertThat(resolved.getBoolean("showLeaveIn")).isTrue();
        assertThat(resolved.getBoolean("showDestination")).isTrue();
        assertThat(widget.configSchema().field("showLeaveIn")).isPresent();
        assertThat(widget.configSchema().field("showDestination")).isPresent();
        assertThat(widget.configSchema().validate(config("{\"showLeaveIn\":false,\"showDestination\":false}")))
                .isEmpty();
        // an old layout without the keys draws exactly what one with both on draws
        Rectangle bounds = new Rectangle(20, 20, 1000, 600);
        BufferedImage old = render(widget, "{}", bounds, ctx(Locale.GERMANY, TransitDemoData.MORNING));
        BufferedImage on = render(widget, "{\"showLeaveIn\":true,\"showDestination\":true}", bounds,
                ctx(Locale.GERMANY, TransitDemoData.MORNING));
        for (int y = 0; y < old.getHeight(); y++) {
            for (int x = 0; x < old.getWidth(); x++) {
                assertThat(old.getRGB(x, y)).as("at " + x + "," + y).isEqualTo(on.getRGB(x, y));
            }
        }
    }

    @Test
    void withShowLeaveInOffNoTimeUntilDepartureIsDrawnButCancellationsStay() {
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        Rectangle bounds = new Rectangle(20, 20, 1000, 900);
        for (Locale locale : List.of(Locale.GERMANY, Locale.ENGLISH)) {
            List<String> on = drawnTexts(widget, "{}", bounds, ctx(locale, TransitDemoData.MORNING));
            List<String> off = drawnTexts(widget, "{\"showLeaveIn\":false}", bounds,
                    ctx(locale, TransitDemoData.MORNING));
            assertThat(on).anyMatch(DeparturesWidgetTest::isLeaveIn);
            assertThat(off).as(locale.toString()).noneMatch(DeparturesWidgetTest::isLeaveIn);
            String cancelled = locale.getLanguage().equals("de") ? "fällt aus" : "cancelled";
            assertThat(off).contains(cancelled, "MEX12", "MEX18", "06:51");
            assertThat(off).anyMatch(DeparturesWidgetTest::isDestination);
        }
        // outside the windows: the compact "next" lines carry no "in X min" either way
        List<String> next = drawnTexts(widget, "{\"showLeaveIn\":false}", bounds,
                ctx(Locale.GERMANY, TransitDemoData.LATE_MORNING));
        assertThat(next).anyMatch(t -> t.startsWith("nächste")).noneMatch(DeparturesWidgetTest::isLeaveIn);
    }

    @Test
    void withShowDestinationOffNoDestinationIsDrawnButTheHeadingAndPlatformStay() {
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        for (Rectangle bounds : HALF_AND_FULL) {
            for (String style : List.of("compact", "large")) {
                List<String> on = drawnTexts(widget, "{\"style\":\"" + style + "\"}", bounds,
                        ctx(Locale.GERMANY, TransitDemoData.MORNING));
                List<String> off = drawnTexts(widget, "{\"style\":\"" + style + "\",\"showDestination\":false}",
                        bounds, ctx(Locale.GERMANY, TransitDemoData.MORNING));
                assertThat(on).as(bounds + " " + style).anyMatch(DeparturesWidgetTest::isDestination);
                assertThat(off).as(bounds + " " + style).noneMatch(DeparturesWidgetTest::isDestination)
                        .contains("Anna: Heilbronn", "MEX12", "Gl. 2", "06:51", "+3", "fällt aus");
            }
        }
    }

    @Test
    void aHalfWidthBoardWithBothOptionsOffShowsEveryColumnUncut() {
        DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(Scenario.FRESH));
        String both = "\"showLeaveIn\":false,\"showDestination\":false";
        for (Locale locale : List.of(Locale.GERMANY, Locale.ENGLISH)) {
            for (String style : List.of("compact", "large")) {
                List<String> texts = drawnTexts(widget, "{\"commutes\":[\"1\",\"2\"],\"style\":\"" + style
                        + "\"," + both + "}", HALF_AND_FULL.getFirst(), ctx(locale, TransitDemoData.MORNING));
                String platform = locale.getLanguage().equals("de") ? "Gl. " : "Pl. ";
                assertThat(texts).as(locale + " " + style)
                        .contains("MEX12", "MEX18", "+3", "+5", platform + "2", platform + "1", platform + "3")
                        .noneMatch(t -> t.endsWith("…") && !t.startsWith("Daten") && !t.startsWith("Data"));
            }
        }
    }

    @Test
    void theRowOptionsStayInsideTheBoundsAndRenderDeterministically() {
        for (Scenario scenario : Scenario.values()) {
            DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(scenario));
            for (Rectangle bounds : HALF_AND_FULL) {
                for (String style : List.of("compact", "large")) {
                    for (Locale locale : List.of(Locale.GERMANY, Locale.ENGLISH)) {
                        for (String options : List.of("", ",\"showLeaveIn\":false", ",\"showDestination\":false",
                                ",\"showLeaveIn\":false,\"showDestination\":false")) {
                            String config = "{\"style\":\"" + style + "\",\"maxRows\":20" + options + "}";
                            String what = scenario + " " + bounds.width + " " + style + " " + locale + " " + config;
                            Rectangle shifted = new Rectangle(bounds.x + 20, bounds.y + 20, bounds.width,
                                    bounds.height);
                            BufferedImage a = render(widget, config, shifted, ctx(locale, TransitDemoData.MORNING));
                            BufferedImage b = render(widget, config, shifted, ctx(locale, TransitDemoData.MORNING));
                            assertThat(outsideIsWhite(a, shifted)).as(what).isTrue();
                            assertThat(darkPixels(a, shifted)).as(what).isPositive();
                            for (int y = 0; y < a.getHeight(); y += 1) {
                                for (int x = 0; x < a.getWidth(); x += 1) {
                                    if (a.getRGB(x, y) != b.getRGB(x, y)) {
                                        throw new AssertionError(what + " differs at " + x + "," + y);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void withoutTheDestinationTheDelayAndPlatformStayAsLongAsTheyFit() {
        // half width: everything fits, no direction column
        DeparturesWidget.Columns half = DeparturesWidget.columns(536, 80, 30, 90, 70, 0, 10, 89, 30, false);
        assertThat(half.delay()).isTrue();
        assertThat(half.platform()).isTrue();
        assertThat(half.line()).isEqualTo(90);
        assertThat(half.direction()).isZero();
        // narrow: the platform goes first, then the delay; the label is cut last
        DeparturesWidget.Columns narrow = DeparturesWidget.columns(260, 80, 30, 90, 70, 0, 10, 43, 30, false);
        assertThat(narrow.delay()).isTrue();
        assertThat(narrow.platform()).isFalse();
        DeparturesWidget.Columns tiny = DeparturesWidget.columns(150, 80, 30, 90, 70, 0, 10, 25, 30, false);
        assertThat(tiny.delay()).isFalse();
        assertThat(tiny.platform()).isFalse();
        assertThat(tiny.line()).isEqualTo(60);
        // a leave column (cancellations) keeps its room
        assertThat(DeparturesWidget.columns(536, 80, 30, 90, 70, 140, 10, 89, 30, false).platform()).isTrue();
        assertThat(DeparturesWidget.columns(330, 80, 30, 90, 70, 140, 10, 55, 30, false).platform()).isFalse();
    }
}
