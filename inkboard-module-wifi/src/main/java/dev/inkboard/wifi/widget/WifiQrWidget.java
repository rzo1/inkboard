package dev.inkboard.wifi.widget;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.wifi.WifiModule;
import dev.inkboard.wifi.qr.WifiCredentials;
import dev.inkboard.wifi.qr.WifiQr;
import dev.inkboard.wifi.store.CredentialsLookup;
import dev.inkboard.wifi.store.WifiNetwork;
import dev.inkboard.wifi.store.WifiNetworks;
import dev.inkboard.wifi.widget.QrTextBlock.Entry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code wifi.qr}: a QR code that joins the chosen Wi-Fi network when a guest scans it with the phone camera
 * ({@link dev.inkboard.wifi.qr.WifiPayload}), with an optional caption, the network name, the password in plain
 * text and a "scan me" hint. Wide widgets put the text right of the code, tall ones below it ({@code layout: auto}).
 *
 * <p>The code is pure black on white with a quiet zone of {@value WifiQr#QUIET_ZONE} modules, an integer number of
 * pixels per module, drawn without anti-aliasing and as large as the widget allows (text gives way first). Below 3
 * pixels per module the widget draws a "too small" notice instead of an unreadable code.
 *
 * <p>The password is decrypted for the render only ({@link WifiNetworks#credentials}); it is never logged, never in
 * a message and never in the widget configuration (which only holds the network id). A deleted network, a missing
 * choice and an unreadable password are friendly notice boxes. Deterministic for given data.
 */
@ApplicationScoped
public class WifiQrWidget implements WidgetType {

    public static final String ID = "wifi.qr";

    public static final String NETWORK = "network";
    public static final String CAPTION = "caption";
    public static final String SHOW_SSID = "showSsid";
    public static final String SHOW_PASSWORD = "showPassword";
    public static final String SHOW_HINT = "showHint";
    public static final String LAYOUT = "layout";

    /** The editor's "nothing chosen" option of the network field (also what a deleted network resolves to). */
    public static final String NONE = "";

    /** The smallest module that phones still read reliably from an e-ink screen. */
    public static final int MIN_MODULE_PX = 3;

    /** Auto layout: side by side when the widget is at least this much wider than high. */
    static final double WIDE_RATIO = 1.3;

    /** Font size steps of the text, largest first. */
    private static final double[] FACTORS = {1.0, 0.85, 0.72, 0.6, 0.5};
    /** Smallest size step at which a value is still preferred on one line over two lines at a larger size. */
    private static final double ONE_LINE_MIN_FACTOR = 0.72;

    @Inject
    WifiNetworks source;

    public WifiQrWidget() {
    }

    public WifiQrWidget(WifiNetworks source) {
        this.source = source;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return WifiModule.text("widget.qr.name");
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(2, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(6, 4);
    }

    @Override
    public ConfigSchema configSchema() {
        List<ConfigOption> options = new ArrayList<>();
        options.add(new ConfigOption(NONE, WifiModule.text("config.network.none")));
        try {
            for (WifiNetwork network : source.networks()) {
                String label = network.name().equals(network.ssid()) ? network.name()
                        : network.name() + " (" + network.ssid() + ")";
                options.add(ConfigOption.of(Long.toString(network.id()), label, label));
            }
        } catch (RuntimeException e) {
            // the editor still works with the "none" choice; rendering reports the database problem itself
        }
        return ConfigSchema.builder()
                .select(NETWORK, WifiModule.text("config.network"), NONE, options)
                .text(CAPTION, WifiModule.text("config.caption"), "")
                .bool(SHOW_SSID, WifiModule.text("config.showSsid"), true)
                .bool(SHOW_PASSWORD, WifiModule.text("config.showPassword"), false)
                .bool(SHOW_HINT, WifiModule.text("config.showHint"), true)
                .select(LAYOUT, WifiModule.text("config.layout"), Layout.AUTO.wireName(), List.of(
                        new ConfigOption(Layout.AUTO.wireName(), WifiModule.text("config.layout.auto")),
                        new ConfigOption(Layout.SIDE.wireName(), WifiModule.text("config.layout.side")),
                        new ConfigOption(Layout.STACKED.wireName(), WifiModule.text("config.layout.stacked"))))
                .build();
    }

    /** Where the text goes. */
    public enum Layout {
        AUTO, SIDE, STACKED;

        public String wireName() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Layout parse(String value) {
            for (Layout layout : values()) {
                if (layout.wireName().equals(value)) {
                    return layout;
                }
            }
            return AUTO;
        }
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        Locale locale = ctx.locale();
        String chosen = config.getString(NETWORK, NONE);
        if (chosen.isEmpty() || !chosen.chars().allMatch(Character::isDigit) || chosen.length() > 18) {
            boolean none;
            try {
                none = source.networks().isEmpty();
            } catch (RuntimeException e) {
                NoticeBox.paint(g, bounds, ctx, WifiModule.text(locale, "loadFailed.title"),
                        WifiModule.text(locale, "loadFailed.detail"));
                return;
            }
            String key = none ? "noNetworks" : "noNetwork";
            NoticeBox.paintInfo(g, bounds, ctx, WifiModule.text(locale, key + ".title"),
                    WifiModule.text(locale, key + ".detail"));
            return;
        }
        CredentialsLookup lookup;
        try {
            lookup = source.credentials(Long.parseLong(chosen));
        } catch (RuntimeException e) {
            NoticeBox.paint(g, bounds, ctx, WifiModule.text(locale, "loadFailed.title"),
                    WifiModule.text(locale, "loadFailed.detail"));
            return;
        }
        switch (lookup) {
            case CredentialsLookup.Missing missing -> NoticeBox.paintInfo(g, bounds, ctx,
                    WifiModule.text(locale, "noNetwork.title"), WifiModule.text(locale, "noNetwork.detail"));
            case CredentialsLookup.Unreadable unreadable -> NoticeBox.paint(g, bounds, ctx,
                    WifiModule.text(locale, "unreadable.title"), WifiModule.text(locale, "unreadable.detail"));
            case CredentialsLookup.Found found -> paint(g, bounds, config, ctx, found.name(), found.credentials());
        }
    }

    private static void paint(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx, String name,
            WifiCredentials credentials) {
        WifiQr qr = WifiQr.encode(credentials.payload());
        int total = qr.sizeWithQuietZone();
        int alonePx = Math.min(bounds.width, bounds.height) / total;
        if (alonePx < MIN_MODULE_PX) {
            NoticeBox.paintInfo(g, bounds, ctx, WifiModule.text(ctx.locale(), "tooSmall.title"),
                    WifiModule.text(ctx.locale(), "tooSmall.detail"));
            return;
        }
        g.setColor(ctx.palette().white());
        g.fill(bounds);

        List<Entry> entries = entries(config, ctx, name, credentials);
        Layout layout = Layout.parse(config.getString(LAYOUT, Layout.AUTO.wireName()));
        if (layout == Layout.AUTO) {
            layout = bounds.width >= bounds.height * WIDE_RATIO ? Layout.SIDE : Layout.STACKED;
        }
        int gap = ctx.px(6);
        Placement placement = layout == Layout.SIDE
                ? side(g, bounds, ctx, entries, total, gap)
                : stacked(g, bounds, ctx, entries, total, gap, alonePx);
        if (placement == null) {
            // the text does not fit next to a readable code: the code alone, as large as possible
            int q = alonePx * total;
            placement = new Placement(bounds.x + (bounds.width - q) / 2, bounds.y + (bounds.height - q) / 2, alonePx,
                    null, 0, 0, TextPainter.Align.CENTER, 0);
        }
        paintQr(g, qr, placement.qrX(), placement.qrY(), placement.modulePx(), ctx);
        if (placement.block() != null) {
            placement.block().paint(g, placement.textX(), placement.textY(), placement.textWidth(),
                    placement.align());
        }
    }

    /** Where the code and the text go. {@code block} is {@code null} for the code alone. */
    private record Placement(int qrX, int qrY, int modulePx, QrTextBlock block, int textX, int textY,
            TextPainter.Align align, int textWidth) {
    }

    /**
     * Code left, text right. The code takes the full height up to 55 % of the width; the text adapts its size and
     * gives up entries (lowest priority first) until it fits the column. {@code null} if the code would be too small.
     */
    private static Placement side(Graphics2D g, Rectangle bounds, RenderContext ctx, List<Entry> entries, int total,
            int gap) {
        int px = Math.min(bounds.height, bounds.width * 11 / 20) / total;
        if (px < MIN_MODULE_PX) {
            return null;
        }
        int q = px * total;
        int textWidth = bounds.width - q - gap;
        QrTextBlock block = textWidth < ctx.px(80) ? null
                : fitted(g, ctx, entries, textWidth, height -> height <= bounds.height);
        if (block == null) {
            return new Placement(bounds.x + (bounds.width - q) / 2, bounds.y + (bounds.height - q) / 2, px, null, 0,
                    0, TextPainter.Align.LEFT, 0);
        }
        int groupWidth = q + gap + block.width();
        int x = bounds.x + (bounds.width - groupWidth) / 2;
        return new Placement(x, bounds.y + (bounds.height - q) / 2, px, block, x + q + gap,
                bounds.y + (bounds.height - block.height()) / 2, TextPainter.Align.LEFT, textWidth);
    }

    /**
     * Code on top, text below, centered as a group. The text adapts its size and gives up entries until the code
     * keeps at least 60 % of the module size it would have alone (and never less than {@link #MIN_MODULE_PX}).
     */
    private static Placement stacked(Graphics2D g, Rectangle bounds, RenderContext ctx, List<Entry> entries,
            int total, int gap, int alonePx) {
        int wanted = Math.max(MIN_MODULE_PX, (alonePx * 6 + 9) / 10);
        QrTextBlock block = fitted(g, ctx, entries, bounds.width, height -> {
            int side = Math.min(bounds.width, bounds.height - gap - height);
            return side / total >= wanted;
        });
        if (block == null) {
            return null;
        }
        int px = Math.min(bounds.width, bounds.height - gap - block.height()) / total;
        int q = px * total;
        int groupHeight = q + gap + block.height();
        int y = bounds.y + (bounds.height - groupHeight) / 2;
        return new Placement(bounds.x + (bounds.width - q) / 2, y, px, block, bounds.x, y + q + gap,
                TextPainter.Align.CENTER, bounds.width);
    }

    /**
     * The text block with the most entries, at the largest size, that is complete at {@code width} and whose height
     * {@code fits}; {@code null} if not even one entry fits. Entries are given up lowest priority first.
     */
    private static QrTextBlock fitted(Graphics2D g, RenderContext ctx, List<Entry> entries, int width,
            java.util.function.IntPredicate fits) {
        List<Entry> kept = new ArrayList<>(entries);
        while (!kept.isEmpty()) {
            // a value (password) on one line at a somewhat smaller size reads better than broken onto two
            for (double factor : FACTORS) {
                QrTextBlock block = factor < ONE_LINE_MIN_FACTOR ? null
                        : QrTextBlock.layout(g, ctx, kept, factor, width, 1);
                if (block != null && fits.test(block.height())) {
                    return block;
                }
            }
            for (double factor : FACTORS) {
                QrTextBlock block = QrTextBlock.layout(g, ctx, kept, factor, width);
                if (block != null && fits.test(block.height())) {
                    return block;
                }
            }
            Entry weakest = kept.stream().min(java.util.Comparator.comparingInt(Entry::priority)).orElseThrow();
            kept.remove(weakest);
        }
        return null;
    }

    /** What the text shows, in display order. */
    private static List<Entry> entries(JsonObject config, RenderContext ctx, String name,
            WifiCredentials credentials) {
        Locale locale = ctx.locale();
        List<Entry> entries = new ArrayList<>();
        String caption = config.getString(CAPTION, "").strip();
        entries.add(Entry.title(caption.isEmpty() ? name : caption, 2));
        if (config.getBoolean(SHOW_SSID, true)) {
            entries.add(Entry.field(WifiModule.text(locale, "render.ssid"), credentials.ssid(), 4));
        }
        if (!credentials.security().hasPassword()) {
            entries.add(Entry.note(WifiModule.text(locale, "render.open"), 3));
        } else if (config.getBoolean(SHOW_PASSWORD, false)) {
            entries.add(Entry.literal(WifiModule.text(locale, "render.password"), credentials.password(), 5));
        }
        if (config.getBoolean(SHOW_HINT, true)) {
            entries.add(Entry.note(WifiModule.text(locale, "render.hint"), 1));
        }
        return entries;
    }

    /**
     * Draws the code: a white square of {@code (size + 2 × quiet zone) × px} pixels with the dark modules as
     * {@code px × px} black squares, without anti-aliasing, so every module edge is on a pixel boundary.
     */
    static void paintQr(Graphics2D g, WifiQr qr, int x, int y, int px, RenderContext ctx) {
        Graphics2D q = (Graphics2D) g.create();
        try {
            q.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            q.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            int total = qr.sizeWithQuietZone() * px;
            q.setColor(ctx.palette().white());
            q.fillRect(x, y, total, total);
            q.setColor(ctx.palette().black());
            int origin = WifiQr.QUIET_ZONE * px;
            for (int row = 0; row < qr.size(); row++) {
                int col = 0;
                while (col < qr.size()) {
                    if (!qr.dark(col, row)) {
                        col++;
                        continue;
                    }
                    int start = col;
                    while (col < qr.size() && qr.dark(col, row)) {
                        col++;
                    }
                    q.fillRect(x + origin + start * px, y + origin + row * px, (col - start) * px, px);
                }
            }
        } finally {
            q.dispose();
        }
    }
}
