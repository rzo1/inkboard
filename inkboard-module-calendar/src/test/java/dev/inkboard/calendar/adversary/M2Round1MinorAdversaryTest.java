package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.demo.CalendarDemoData;
import dev.inkboard.calendar.demo.InMemoryCalendarSource;
import dev.inkboard.calendar.subscription.SubscriptionInput;
import dev.inkboard.calendar.widget.AgendaWidget;
import dev.inkboard.calendar.widget.TodayWidget;
import dev.inkboard.calendar.widget.WeekWidget;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Adversary M2 round 1, MINOR findings (opt-in with {@code -Dinkboard.adversary.minor=true}).
 */
class M2Round1MinorAdversaryTest {

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private static RenderContext ctx() {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, CalendarDemoData.ZONE, null,
                null)).clock(Clock.fixed(CalendarDemoData.CLOCK, ZoneOffset.UTC)).persons(CalendarDemoData.persons())
                .build();
    }

    private static BufferedImage renderUnclipped(WidgetType widget, String config, Rectangle bounds) {
        BufferedImage image = new BufferedImage(bounds.x + bounds.width + 200, bounds.y + bounds.height + 200,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        widget.render(g, bounds, widget.configSchema().resolve(json(config)), ctx());
        g.dispose();
        return image;
    }

    private static int inkOutside(BufferedImage image, Rectangle bounds) {
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (!bounds.contains(x, y) && (image.getRGB(x, y) & 0xff) < 200) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * The builder's "without leaving their bounds" test renders through a clip, so its
     * {@code outsideIsWhite} assertion can never fail. Without the clip the widgets do draw outside
     * their bounds at the minimum sizes the editor allows: in production the page renderer's clip
     * then cuts glyphs (and the "+ n weitere" line) in half instead of the widget laying out within
     * its area.
     */
    @Test
    void widgetsLayOutWithinTheirBoundsWithoutRelyingOnTheClip() {
        InMemoryCalendarSource demo = CalendarDemoData.source();
        List<WidgetType> widgets = List.of(new AgendaWidget(demo), new TodayWidget(demo), new WeekWidget(demo));
        // 1 column x 1 row .. min sizes on the 1072 x 1448 reference target (12 columns of ~89 px, rows ~89 px)
        int[][] sizes = {{90, 60}, {178, 89}, {268, 178}, {357, 267}, {536, 120}};
        List<String> overflowing = new ArrayList<>();
        for (WidgetType widget : widgets) {
            for (int[] size : sizes) {
                Rectangle bounds = new Rectangle(100, 100, size[0], size[1]);
                int outside = inkOutside(renderUnclipped(widget, "{}", bounds), bounds);
                if (outside > 0) {
                    overflowing.add(widget.id() + " " + size[0] + "x" + size[1] + ": " + outside + " px outside");
                }
            }
        }
        assertThat(overflowing).isEmpty();
    }

    /**
     * Decision row "Calendar widgets": lenient resolution keeps the still-existing choices "so deleting
     * one of two chosen calendars must not suddenly show all". Deleting the only (or every) chosen
     * calendar does exactly that: the filtered selection is empty, and empty means "all calendars", so
     * a widget configured for one person's calendar suddenly shows every calendar of the household.
     */
    @Test
    void deletingTheOnlyChosenCalendarDoesNotTurnTheWidgetIntoAllCalendars() {
        InMemoryCalendarSource demo = CalendarDemoData.source();
        AgendaWidget widget = new AgendaWidget(demo);
        // calendar 99 was chosen and has been deleted since
        JsonObject resolved = widget.configSchema().resolve(json("{\"calendars\":[\"99\"],\"includeShared\":true}"));

        assertThat(resolved.getJsonArray("calendars")).as("the stored choice of a deleted calendar")
                .isNotEmpty();
    }

    /**
     * Pre-work invariant: everything that holds a feed URL or credentials has a redacted
     * {@code toString}. {@code SubscriptionInput} is a record with the default {@code toString}, so
     * any log line or exception message that prints it shows the plain password and the secret feed URL.
     */
    @Test
    void subscriptionInputDoesNotPrintItsPasswordOrSecretUrl() {
        SubscriptionInput input = SubscriptionInput.merge(null, json("{\"name\":\"A\",\"kind\":\"ics\","
                + "\"url\":\"https://calendar.example.org/private-0123456789abcdef/basic.ics\",\"username\":\"anna\","
                + "\"password\":\"app-geheim\"}"));

        assertThat(input.toString()).doesNotContain("app-geheim").doesNotContain("private-0123456789abcdef");
    }
}
