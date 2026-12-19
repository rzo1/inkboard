package dev.inkboard.messages.widget;

import dev.inkboard.messages.MessagesModule;
import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.DocumentText;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.TextSize;
import dev.inkboard.messages.render.RichTextRenderer;
import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.store.MessageService;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigField;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.config.FieldType;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.render.PersonMarkers;
import dev.inkboard.spi.render.RenderContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Widget {@code messages.message}: one owner-written message, chosen from the enabled messages whose
 * schedule is active (in the target's time zone) and that the configuration selects (optionally only
 * messages addressed to certain persons); with several, the rotation decides. Drawn by
 * {@link RichTextRenderer} (shrink to fit, never overflows); the addressees' person markers take a
 * strip of the widget (top row, or a left column in wide, low widgets) and the text fits into the rest.
 */
@ApplicationScoped
public class MessageWidget implements WidgetType {

    public static final String ID = MessagesModule.ID + ".message";
    /** Data source id of the {@linkplain RenderContext#reportData data report}. */
    public static final String SOURCE_ID = MessagesModule.ID + ".content";

    private static final Logger LOG = LogManager.getLogger(MessageWidget.class);

    @Inject
    private MessageService messages;

    @Inject
    private RefreshCounter counter;

    /** For CDI. */
    public MessageWidget() {
    }

    /** Without CDI (tests, gallery). */
    public MessageWidget(MessageService messages, RefreshCounter counter) {
        this.messages = messages;
        this.counter = counter;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return MessagesModule.text("widget.message.name");
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(2, 1);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 4);
    }

    /** Options of the message and tag fields come from the database. */
    @Override
    public ConfigSchema configSchema() {
        List<Message> all = List.of();
        List<String> tags = List.of();
        try {
            all = messages.messages();
            tags = messages.tags();
        } catch (RuntimeException e) {
            LOG.warn("Messages for the widget configuration unavailable: {}", e.toString());
        }
        return schema(all, tags);
    }

    static ConfigSchema schema(List<Message> all, List<String> tags) {
        List<ConfigOption> messageOptions = new ArrayList<>();
        messageOptions.add(new ConfigOption("", MessagesModule.text("widget.message.message.none")));
        for (Message message : all) {
            messageOptions.add(new ConfigOption(message.id(), LocalizedText.same(message.title())));
        }
        return ConfigSchema.builder()
                .select("mode", MessagesModule.text("widget.message.mode"), "all", List.of(
                        option("all", "widget.message.mode.all"),
                        option("fixed", "widget.message.mode.fixed"),
                        option("tags", "widget.message.mode.tags")))
                .select("message", MessagesModule.text("widget.message.message"), "", messageOptions)
                .multiSelect("tags", MessagesModule.text("widget.message.tags"), List.of(),
                        tags.stream().map(tag -> new ConfigOption(tag, LocalizedText.same(tag))).toList())
                .select("rotation", MessagesModule.text("widget.message.rotation"), "day", List.of(
                        option("day", "widget.message.rotation.day"),
                        option("refresh", "widget.message.rotation.refresh"),
                        option("random", "widget.message.rotation.random")))
                .select("align", MessagesModule.text("widget.message.align"), "auto", List.of(
                        option("auto", "widget.message.align.auto"),
                        option("left", "widget.message.align.left"),
                        option("center", "widget.message.align.center"),
                        option("right", "widget.message.align.right")))
                .select("vertical", MessagesModule.text("widget.message.vertical"), "center", List.of(
                        option("center", "widget.message.vertical.center"),
                        option("top", "widget.message.vertical.top")))
                .select("size", MessagesModule.text("widget.message.size"), "large", List.of(
                        option("small", "widget.message.size.small"),
                        option("medium", "widget.message.size.medium"),
                        option("large", "widget.message.size.large"),
                        option("xlarge", "widget.message.size.xlarge")))
                .select("empty", MessagesModule.text("widget.message.empty"), "hide", List.of(
                        option("hide", "widget.message.empty.hide"),
                        option("fallback", "widget.message.empty.fallback")))
                .field(new ConfigField("fallbackText", FieldType.TEXT, MessagesModule.text("widget.message.fallbackText"),
                        null, Json.createValue(""), false, List.of(), null, null, 200))
                .bool("border", MessagesModule.text("widget.message.border"), false)
                .bool("showAddressee", MessagesModule.text("widget.message.showAddressee"), true)
                .persons("persons", MessagesModule.text("widget.message.persons"), ConfigField.EmptyMeans.ALL)
                .bool("includeEveryone", MessagesModule.text("widget.message.includeEveryone"), true)
                .build();
    }

    private static ConfigOption option(String value, String key) {
        return new ConfigOption(value, MessagesModule.text(key));
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        MessageWidgetConfig settings = MessageWidgetConfig.of(config);
        List<Message> eligible = MessageSelection.eligible(messages.enabledMessages(), settings,
                ctx.clock().instant(), ctx.zone());
        // messages are read from the database at every render: the data is always current
        ctx.reportData(SOURCE_ID, MessagesModule.text("source.messages"), ctx.clock().instant(), Duration.ofDays(1));
        String key = config.toString() + '|' + ctx.target().width() + 'x' + ctx.target().height() + '|'
                + ctx.zone().getId();
        long count = settings.rotation() == MessageWidgetConfig.Rotation.REFRESH && eligible.size() > 1
                ? counter.next(key, ctx) : 0;
        Optional<Message> message = MessageSelection.pick(eligible, settings, ctx.today(), count, key);
        RichDocument document;
        List<Person> addressees = List.of();
        if (message.isPresent()) {
            document = message.get().content();
            addressees = persons(message.get().addressees(), ctx);
        } else if (settings.showFallback() && DocumentText.hasVisible(fallback(settings.fallbackText()))) {
            document = RichDocument.plain(fallback(settings.fallbackText()), Align.CENTER, TextSize.M);
        } else {
            return;
        }
        renderDocument(g, bounds, document, addressees, settings, ctx);
    }

    /** The addressees that exist, in the household's order (a deleted person is simply left out). */
    static List<Person> persons(List<Long> ids, RenderContext ctx) {
        return ctx.persons().stream().filter(person -> ids.contains(person.id())).toList();
    }

    /** The fallback text under the rules of message text; a text with forbidden characters is not shown. */
    private static String fallback(String text) {
        try {
            return DocumentText.normalize(text);
        } catch (DocumentText.InvalidTextException e) {
            return "";
        }
    }

    /** Draws a document without addressee markers. */
    public static RichTextRenderer.Result renderDocument(Graphics2D g, Rectangle bounds, RichDocument document,
            MessageWidgetConfig settings, RenderContext ctx) {
        return renderDocument(g, bounds, document, List.of(), settings, ctx);
    }

    /**
     * Draws a document the way this widget does (also used by the preview of unsaved messages), with the
     * markers of {@code addressees} if the configuration shows them.
     */
    public static RichTextRenderer.Result renderDocument(Graphics2D g, Rectangle bounds, RichDocument document,
            List<Person> addressees, MessageWidgetConfig settings, RenderContext ctx) {
        return draw(g, bounds, document, addressees, settings, ctx).text();
    }

    /**
     * What {@link #draw} drew.
     *
     * @param text     the rich-text renderer's result (in {@code textArea})
     * @param textArea the room the text got (the widget minus border padding and the marker strip)
     * @param badges   the boxes of the person markers drawn, in order
     */
    record Drawn(RichTextRenderer.Result text, Rectangle textArea, List<Rectangle> badges) {
    }

    static Drawn draw(Graphics2D g, Rectangle bounds, RichDocument document, List<Person> addressees,
            MessageWidgetConfig settings, RenderContext ctx) {
        Rectangle area = new Rectangle(bounds);
        if (settings.border()) {
            int line = ctx.px(3);
            g.setColor(ctx.palette().dark());
            g.setStroke(new BasicStroke(line));
            g.drawRect(bounds.x + line / 2, bounds.y + line / 2, bounds.width - line, bounds.height - line);
            int pad = ctx.px(16);
            area = new Rectangle(bounds.x + pad, bounds.y + pad, bounds.width - 2 * pad, bounds.height - 2 * pad);
        }
        if (area.width < 4 || area.height < 4) {
            return new Drawn(new RichTextRenderer.Result(0, 0, true, 0, 0), area, List.of());
        }
        Strip strip = settings.showAddressee() && !addressees.isEmpty()
                ? strip(area, addressees.size(), settings.baseSize(), ctx) : Strip.NONE;
        Rectangle textArea = strip.textArea(area);
        g.setColor(ctx.palette().black());
        RichTextRenderer.Options options = new RichTextRenderer.Options(ctx.px(settings.baseSize()), ctx.px(16),
                settings.alignOverride(), settings.vertical(), ctx.locale());
        RichTextRenderer.Result result = RichTextRenderer.render(g, textArea, document, options, ctx.fonts());
        if (strip.count() == 0) {
            return new Drawn(result, textArea, List.of());
        }
        // the markers go with the text block: above its first line (row), or beside it (column)
        int textTop = settings.vertical() == RichTextRenderer.VerticalAlign.CENTER
                ? textArea.y + Math.max(0, (textArea.height - result.height()) / 2) : textArea.y;
        int size = strip.size();
        int gap = strip.gap();
        int width = strip.count() * size + (strip.count() - 1) * gap;
        int x;
        int y;
        if (strip.row()) {
            Align align = settings.alignOverride() != null ? settings.alignOverride()
                    : document.paragraphs().isEmpty() ? Align.LEFT : document.paragraphs().getFirst().align();
            x = switch (align) {
                case LEFT -> area.x;
                case CENTER -> area.x + (area.width - width) / 2;
                case RIGHT -> area.x + area.width - width;
            };
            y = Math.max(area.y, textTop - size - gap);
        } else {
            x = area.x;
            y = Math.min(Math.max(area.y, textTop), area.y + area.height - size);
        }
        List<Rectangle> badges = new ArrayList<>();
        for (int i = 0; i < strip.count(); i++) {
            Rectangle box = new Rectangle(x + i * (size + gap), y, size, size);
            badge(g, addressees.get(i), box, ctx);
            badges.add(box);
        }
        return new Drawn(result, textArea, List.copyOf(badges));
    }

    /** Smallest room the text keeps next to the markers; with less, the markers are left out. */
    static final int MIN_TEXT_ROOM = 40;

    /**
     * Where the addressees' markers go.
     *
     * @param row   a row above the text (else a column of markers side by side on the left)
     * @param count how many markers fit (0: none, the text gets the whole area)
     */
    record Strip(boolean row, int count, int size, int gap) {

        static final Strip NONE = new Strip(true, 0, 0, 0);

        /** The room left for the text. */
        Rectangle textArea(Rectangle area) {
            if (count == 0) {
                return area;
            }
            if (row) {
                return new Rectangle(area.x, area.y + size + gap, area.width, area.height - size - gap);
            }
            int width = count * size + (count - 1) * gap + gap;
            return new Rectangle(area.x + width, area.y, area.width - width, area.height);
        }
    }

    /**
     * The marker strip of a widget area: a row above the text, or, in an area at least twice as wide as
     * high (or too low for a row plus text), a column on the left using at most a third of the width. The
     * badges grow with the configured text size (34 to 56 reference pixels). As many markers as fit; none
     * if the text would keep less than {@value #MIN_TEXT_ROOM} reference pixels.
     */
    static Strip strip(Rectangle area, int addressees, int baseSize, RenderContext ctx) {
        int gap = ctx.px(8);
        int minText = ctx.px(MIN_TEXT_ROOM);
        int size = ctx.px(Math.clamp(Math.round(baseSize * 0.7f), PersonMarkers.DEFAULT_SIZE, 56));
        size = Math.min(size, Math.max(1, area.height / 4));
        size = Math.max(size, Math.min(PersonMarkers.size(ctx), area.height));
        if (area.width < 2 * area.height && area.height - size - gap >= minText) {
            int count = Math.min(addressees, Math.max(0, (area.width + gap) / (size + gap)));
            return count == 0 ? Strip.NONE : new Strip(true, count, size, gap);
        }
        size = Math.min(size, area.height);
        int count = Math.min(addressees, Math.max(0, (area.width / 3 + gap) / (size + gap)));
        if (count == 0 || size < ctx.px(12) || area.width - (count * (size + gap)) < minText) {
            return Strip.NONE;
        }
        return new Strip(false, count, size, gap);
    }

    /**
     * One badge in {@code box}: drawn 1 px inside it, because the badge's anti-aliased edge may reach 1 px
     * beyond the size it is given.
     */
    private static void badge(Graphics2D g, Person person, Rectangle box, RenderContext ctx) {
        PersonMarkers.paint(g, person, box.x + 1, box.y + 1, box.width - 2, ctx);
    }

    /** {@link #draft(Supplier, List)} without addressees. */
    public WidgetType draft(Supplier<RichDocument> document) {
        return draft(document, List.of());
    }

    /**
     * The same widget, but showing {@code document} (addressed to {@code addressees}) instead of a stored
     * message: the preview of a message that is being edited ({@code POST /api/admin/messages/preview.png}).
     */
    public WidgetType draft(Supplier<RichDocument> document, List<Long> addressees) {
        MessageWidget self = this;
        return new WidgetType() {
            @Override
            public String id() {
                return ID;
            }

            @Override
            public LocalizedText name() {
                return self.name();
            }

            @Override
            public ConfigSchema configSchema() {
                return schema(List.of(), List.of());
            }

            @Override
            public GridSize minSize() {
                return self.minSize();
            }

            @Override
            public GridSize defaultSize() {
                return self.defaultSize();
            }

            @Override
            public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
                renderDocument(g, bounds, document.get(), persons(addressees, ctx), MessageWidgetConfig.of(config), ctx);
            }
        };
    }
}
