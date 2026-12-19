package dev.inkboard.messages.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.doc.TextSize;
import dev.inkboard.messages.render.RichTextRenderer;
import dev.inkboard.messages.schedule.Schedule;
import dev.inkboard.messages.store.Message;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.StringReader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Addressee markers of {@code messages.message}: where they go, that nothing leaves the widget, that the
 * text still shrinks to fit the rest, the person filter, and that a deleted person simply has no marker.
 */
class MessageWidgetAddresseeTest {

    private static final Person ANNA = new Person(1, "Anna", "AN", new PersonMarker(0, PersonMarker.Style.SOLID), 0,
            true);
    private static final Person BEN = new Person(2, "Ben", "BE", new PersonMarker(6, PersonMarker.Style.SOLID), 1,
            true);

    private static RenderContext ctx(List<Person> persons) {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, Locale.GERMAN, ZoneId.of("Europe/Berlin"),
                null, null)).clock(Clock.fixed(Instant.parse("2026-12-07T06:30:00Z"), ZoneOffset.UTC))
                .persons(persons).build();
    }

    private static MessageWidgetConfig config(String json) {
        JsonObject raw = Json.createReader(new StringReader(json)).readObject();
        return MessageWidgetConfig.of(raw);
    }

    private static RichDocument text(String text) {
        return RichDocument.of(Paragraph.of(Align.CENTER, Run.plain(text)));
    }

    private static final RichDocument LONG = text(("Liebe Anna, lieber Ben, denkt heute an den Elternabend, "
            + "die Brotdosen und die Turnbeutel. ").repeat(4));

    record Drawn(BufferedImage image, RichTextRenderer.Result result, MessageWidget.Drawn layout) {
    }

    /** Draws without a clip into a canvas with a 30 px white margin around {@code bounds}. */
    private static Drawn draw(Rectangle bounds, RichDocument document, List<Person> addressees, String config,
            RenderContext ctx) {
        BufferedImage image = new BufferedImage(bounds.x + bounds.width + 30, bounds.y + bounds.height + 30,
                BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        MessageWidget.Drawn layout = MessageWidget.draw(g, bounds, document, addressees, config(config), ctx);
        g.dispose();
        return new Drawn(image, layout.text(), layout);
    }

    private static boolean outsideIsWhite(BufferedImage image, Rectangle bounds) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (!bounds.contains(x, y) && image.getRaster().getSample(x, y, 0) != 255) {
                    return false;
                }
            }
        }
        return true;
    }

    private static int dark(BufferedImage image, Rectangle area) {
        int count = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                if (image.getRaster().getSample(x, y, 0) < 128) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    void markersStayInsideTheWidgetAtEverySizeAndNeverOverlapTheText() {
        RenderContext ctx = ctx(List.of(ANNA, BEN));
        for (int width : new int[] {40, 90, 150, 252, 520, 1056}) {
            for (int height : new int[] {20, 40, 72, 160, 337, 700}) {
                for (String config : List.of("{}", "{\"border\":true}", "{\"vertical\":\"top\"}",
                        "{\"size\":\"xlarge\",\"align\":\"right\"}")) {
                    for (RichDocument document : List.of(text("Hallo ♥"), LONG)) {
                        Rectangle bounds = new Rectangle(30, 30, width, height);
                        Drawn drawn = draw(bounds, document, List.of(ANNA, BEN), config, ctx);
                        String what = width + "x" + height + " " + config;
                        assertThat(outsideIsWhite(drawn.image(), bounds)).as(what).isTrue();
                        for (Rectangle badge : drawn.layout().badges()) {
                            assertThat(bounds.contains(badge)).as(what).isTrue();
                            assertThat(badge.intersects(textBlock(drawn, config))).as(what).isFalse();
                        }
                    }
                }
            }
        }
    }

    /** The rectangle of the drawn text block inside the text area (centered vertically unless "top"). */
    private static Rectangle textBlock(Drawn drawn, String config) {
        Rectangle area = drawn.layout().textArea();
        int height = drawn.result().height();
        int top = config.contains("\"top\"") ? area.y : area.y + Math.max(0, (area.height - height) / 2);
        return new Rectangle(area.x, top, area.width, height);
    }

    @Test
    void tallWidgetsGetARowAboveTheTextWideOnesAColumnBesideIt() {
        RenderContext ctx = ctx(List.of(ANNA, BEN));
        // tall (6 x 4 cells), centered text: the badges in a centered row right above the text block
        Rectangle tall = new Rectangle(30, 30, 520, 337);
        Drawn drawn = draw(tall, text("Hallo"), List.of(ANNA, BEN), "{}", ctx);
        List<Rectangle> badges = drawn.layout().badges();
        assertThat(badges).hasSize(2);
        assertThat(badges.get(0).y).isEqualTo(badges.get(1).y);
        int rowCenter = (badges.get(0).x + badges.get(1).x + badges.get(1).width) / 2;
        assertThat(Math.abs(rowCenter - (tall.x + tall.width / 2))).isLessThanOrEqualTo(2);
        Rectangle textArea = drawn.layout().textArea();
        int textTop = textArea.y + (textArea.height - drawn.result().height()) / 2;
        assertThat(textTop - (badges.get(0).y + badges.get(0).height)).isBetween(0, ctx.px(10));
        assertThat(dark(drawn.image(), badges.get(0))).isGreaterThan(400);
        // the badges grow with the text size: large text (default) gets larger badges than small text
        assertThat(badges.get(0).width).isGreaterThan(ctx.px(34));
        assertThat(draw(tall, text("Hallo"), List.of(ANNA), "{\"size\":\"small\"}", ctx).layout().badges()
                .getFirst().width).isEqualTo(ctx.px(34));

        // wide and low (12 x 1): a column of badges side by side on the left, the text to the right
        Rectangle wide = new Rectangle(30, 30, 1056, 72);
        Drawn low = draw(wide, text("Hallo"), List.of(ANNA, BEN), "{}", ctx);
        assertThat(low.layout().badges()).hasSize(2).allSatisfy(badge -> {
            assertThat(badge.x).isLessThan(low.layout().textArea().x);
            assertThat(wide.contains(badge)).isTrue();
        });
        assertThat(dark(low.image(), low.layout().badges().getFirst())).isGreaterThan(400);
    }

    @Test
    void theTextStillShrinksToFitTheRestAndNeverCoversAMarker() {
        RenderContext ctx = ctx(List.of(ANNA, BEN));
        Rectangle bounds = new Rectangle(30, 30, 520, 337);
        Drawn without = draw(bounds, LONG, List.of(), "{}", ctx);
        Drawn with = draw(bounds, LONG, List.of(ANNA, BEN), "{}", ctx);
        // less room: the same text is drawn at most as large, and it still fits completely into its area
        assertThat(with.result().baseSize()).isLessThanOrEqualTo(without.result().baseSize());
        assertThat(with.result().truncated()).isFalse();
        assertThat(with.result().height()).isLessThanOrEqualTo(with.layout().textArea().height);
        // the strip of the badges is free of text: left and right of the badges there is only white
        Rectangle first = with.layout().badges().getFirst();
        Rectangle last = with.layout().badges().getLast();
        assertThat(dark(with.image(), new Rectangle(bounds.x, first.y, first.x - bounds.x, first.height))).isZero();
        assertThat(dark(with.image(), new Rectangle(last.x + last.width, first.y,
                bounds.x + bounds.width - last.x - last.width, first.height))).isZero();
    }

    @Test
    void showAddresseeOffAndDeletedPersonsDrawNoMarker() {
        Rectangle bounds = new Rectangle(30, 30, 520, 337);
        RenderContext ctx = ctx(List.of(ANNA, BEN));
        byte[] plain = pixels(draw(bounds, text("Hallo"), List.of(), "{}", ctx));
        byte[] off = pixels(draw(bounds, text("Hallo"), List.of(ANNA), "{\"showAddressee\":false}", ctx));
        assertThat(Arrays.equals(plain, off)).isTrue();
        // the widget resolves addressee ids through the render context: a deleted person is simply missing
        assertThat(MessageWidget.persons(List.of(1L, 2L, 99L), ctx)).containsExactly(ANNA, BEN);
        assertThat(MessageWidget.persons(List.of(2L), ctx(List.of(ANNA)))).isEmpty();
    }

    private static byte[] pixels(Drawn drawn) {
        return ((DataBufferByte) drawn.image().getRaster().getDataBuffer()).getData();
    }

    @Test
    void thePersonFilterSelectsAddressedMessagesAndOptionallyThoseForEverybody() {
        Message forAnna = new Message("a", "a", text("A"), true, List.of(), List.of(1L), Schedule.ALWAYS, 1,
                Instant.EPOCH, Instant.EPOCH);
        Message forBoth = new Message("b", "b", text("B"), true, List.of(), List.of(1L, 2L), Schedule.ALWAYS, 1,
                Instant.EPOCH, Instant.EPOCH);
        Message forAll = new Message("c", "c", text("C"), true, List.of(), List.of(), Schedule.ALWAYS, 1,
                Instant.EPOCH, Instant.EPOCH);
        List<Message> all = List.of(forAnna, forBoth, forAll);
        Instant now = Instant.parse("2026-12-07T06:30:00Z");
        ZoneId zone = ZoneId.of("Europe/Berlin");

        assertThat(MessageSelection.eligible(all, config("{}"), now, zone)).containsExactly(forAnna, forBoth, forAll);
        assertThat(MessageSelection.eligible(all, config("{\"persons\":[\"2\"]}"), now, zone))
                .containsExactly(forBoth, forAll);
        assertThat(MessageSelection.eligible(all, config("{\"persons\":[\"2\"],\"includeEveryone\":false}"), now, zone))
                .containsExactly(forBoth);
        assertThat(MessageSelection.eligible(all, config("{\"includeEveryone\":false}"), now, zone))
                .containsExactly(forAnna, forBoth);
        // a filter on a person that no longer exists matches no addressed message
        assertThat(MessageSelection.eligible(all, config("{\"persons\":[\"99\"],\"includeEveryone\":false}"), now,
                zone)).isEmpty();
    }

    @Test
    void theSchemaOffersThePersonFieldsWithDefaults() {
        var schema = MessageWidget.schema(List.of(), List.of());
        assertThat(schema.field("persons").orElseThrow().type()).isEqualTo(dev.inkboard.spi.config.FieldType.PERSONS);
        JsonObject defaults = schema.defaults();
        assertThat(defaults.getBoolean("showAddressee")).isTrue();
        assertThat(defaults.getBoolean("includeEveryone")).isTrue();
        assertThat(config(defaults.toString()).persons()).isEmpty();
        assertThat(TextSize.M).isNotNull();
    }
}
