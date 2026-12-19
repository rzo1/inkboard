package dev.inkboard.wifi.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.module.ModuleCatalog;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.GrayImages;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.wifi.WifiModule;
import dev.inkboard.wifi.demo.WifiDemoData;
import dev.inkboard.wifi.demo.WifiDemoData.Entry;
import dev.inkboard.wifi.qr.WifiCredentials;
import dev.inkboard.wifi.qr.WifiQr;
import dev.inkboard.wifi.qr.WifiSecurity;
import dev.inkboard.wifi.store.CredentialsLookup;
import dev.inkboard.wifi.store.WifiNetwork;
import dev.inkboard.wifi.store.WifiNetworks;
import dev.inkboard.wifi.testsupport.QrDecoder;
import dev.inkboard.wifi.testsupport.QrDecoder.Decoded;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The {@code wifi.qr} widget: the rendered PNG decodes back to the payload (ZXing, as a phone would read it), the
 * code is pure black and white with whole pixels per module and a quiet zone, the layouts, the notices, and the
 * same through the core's page renderer of the Kindle endpoint, also turned by 90°.
 */
class WifiQrWidgetTest {

    private static final long NORMAL = 1;
    private static final long SPECIAL = 2;
    private static final long HIDDEN = 3;
    private static final long OPEN = 4;
    private static final long WEP = 5;
    private static final long SAE = 6;

    private static final Map<Long, Entry> NETWORKS = new LinkedHashMap<>();

    static {
        NETWORKS.put(NORMAL, new Entry("Gäste-WLAN", new WifiCredentials("Inkboard-Gast", WifiSecurity.WPA,
                "Sonnenschein-2026", false)));
        NETWORKS.put(SPECIAL, new Entry("Café", new WifiCredentials("Café;Gäste,1:\"x\"\\", WifiSecurity.WPA,
                "p;a,s:s\"w\\ord 1", false)));
        NETWORKS.put(HIDDEN, new Entry("Versteckt", new WifiCredentials("Geheimnetz", WifiSecurity.WPA,
                "nur-fuer-gaeste", true)));
        NETWORKS.put(OPEN, new Entry("Offen", new WifiCredentials("Bibliothek offen", WifiSecurity.NOPASS, null,
                false)));
        NETWORKS.put(WEP, new Entry("Alt", new WifiCredentials("Altbau", WifiSecurity.WEP, "abcde", false)));
        NETWORKS.put(SAE, new Entry("Neu", new WifiCredentials("Nur-WPA3", WifiSecurity.SAE, "wpa3-only-pass", false)));
    }

    private final WifiQrWidget widget = new WifiQrWidget(WifiDemoData.of(NETWORKS));

    private static String config(long network) {
        return "{\"network\":\"" + network + "\"}";
    }

    private static WifiCredentials credentials(long id) {
        return NETWORKS.get(id).credentials();
    }

    // ---- decoding ----------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(longs = {NORMAL, SPECIAL, HIDDEN, OPEN, WEP, SAE})
    void theRenderedCodeDecodesToThePayload(long id) {
        BufferedImage image = WidgetCanvas.render(widget, config(id), 536, 344);

        Decoded decoded = QrDecoder.decode(image);
        WifiCredentials expected = credentials(id);
        assertThat(decoded.text()).isEqualTo(expected.payload());
        assertThat(decoded.errorCorrection()).isEqualTo("M");
        // ZXing's own Wi-Fi parser (the reader of many Android phones) gets the unescaped values back
        assertThat(decoded.wifi()).isNotNull();
        assertThat(decoded.wifi().getSsid()).isEqualTo(expected.ssid());
        assertThat(decoded.wifi().getNetworkEncryption()).isEqualTo(expected.security().wireName());
        assertThat(decoded.wifi().isHidden()).isEqualTo(expected.hidden());
        if (expected.security().hasPassword()) {
            assertThat(decoded.wifi().getPassword()).isEqualTo(expected.password());
        } else {
            assertThat(decoded.wifi().getPassword()).isNullOrEmpty();
        }
    }

    @Test
    void specialCharactersArriveExactly() {
        Decoded decoded = QrDecoder.decode(WidgetCanvas.render(widget, config(SPECIAL), 600, 600));
        assertThat(decoded.text())
                .isEqualTo("WIFI:T:WPA;S:Café\\;Gäste\\,1\\:\\\"x\\\"\\\\;P:p\\;a\\,s\\:s\\\"w\\\\ord 1;;");
        assertThat(decoded.wifi().getSsid()).isEqualTo("Café;Gäste,1:\"x\"\\");
        assertThat(decoded.wifi().getPassword()).isEqualTo("p;a,s:s\"w\\ord 1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"auto", "side", "stacked"})
    void everyLayoutDecodes(String layout) {
        for (int[] size : new int[][] {{1072, 260}, {536, 344}, {357, 520}, {268, 258}, {1072, 1394}}) {
            BufferedImage image = WidgetCanvas.render(widget, "{\"network\":\"1\",\"layout\":\"" + layout
                    + "\",\"showPassword\":true}", size[0], size[1]);
            assertThat(QrDecoder.decode(image).text()).as("%s at %dx%d", layout, size[0], size[1])
                    .isEqualTo(credentials(NORMAL).payload());
        }
    }

    // ---- the code's pixels -------------------------------------------------------------------------

    @Test
    void theCodeIsPureBlackAndWhiteWithWholePixelsPerModuleAQuietZoneAndCentered() {
        Rectangle bounds = new Rectangle(40, 30, 500, 700);
        BufferedImage image = WidgetCanvas.render(widget, "{\"network\":\"1\",\"layout\":\"stacked\"}", 600, 800,
                bounds, Locale.GERMANY);
        WifiQr qr = WifiQr.encode(credentials(NORMAL).payload());

        // stacked: the first dark pixel from the top is the top-left corner of the top-left finder pattern
        int top = -1;
        int left = -1;
        for (int y = bounds.y; y < bounds.y + bounds.height && top < 0; y++) {
            for (int x = bounds.x; x < bounds.x + bounds.width; x++) {
                if (gray(image, x, y) == 0) {
                    top = y;
                    left = x;
                    break;
                }
            }
        }
        assertThat(top).isPositive();
        int run = 0;
        while (gray(image, left + run, top) == 0) {
            run++;
        }
        assertThat(run % 7).as("the finder's top edge is 7 whole modules").isZero();
        int px = run / 7;
        assertThat(px).isGreaterThanOrEqualTo(WifiQrWidget.MIN_MODULE_PX);
        int quiet = WifiQr.QUIET_ZONE * px;
        int x0 = left - quiet;
        int y0 = top - quiet;
        int side = qr.sizeWithQuietZone() * px;
        assertThat(side).isLessThanOrEqualTo(bounds.width);
        // centered horizontally in the widget (integer rounding: at most one pixel off)
        int leftMargin = x0 - bounds.x;
        int rightMargin = bounds.x + bounds.width - (x0 + side);
        assertThat(Math.abs(leftMargin - rightMargin)).isLessThanOrEqualTo(1);

        // every pixel of the square is 0 or 255 and every module is one uniform px × px block
        TreeSet<Integer> values = new TreeSet<>();
        for (int my = -WifiQr.QUIET_ZONE; my < qr.size() + WifiQr.QUIET_ZONE; my++) {
            for (int mx = -WifiQr.QUIET_ZONE; mx < qr.size() + WifiQr.QUIET_ZONE; mx++) {
                int expected = qr.dark(mx, my) ? 0 : 255;
                for (int dy = 0; dy < px; dy++) {
                    for (int dx = 0; dx < px; dx++) {
                        int value = gray(image, left + mx * px + dx, top + my * px + dy);
                        values.add(value);
                        assertThat(value).as("module %d,%d pixel %d,%d", mx, my, dx, dy).isEqualTo(expected);
                    }
                }
            }
        }
        assertThat(values).containsExactly(0, 255);
        assertThat(y0).isGreaterThanOrEqualTo(bounds.y);
    }

    @Test
    void theCodeGrowsWithTheWidgetAndTheTextGivesWayFirst() {
        int small = modulePx(WidgetCanvas.render(widget, config(NORMAL), 357, 344));
        int large = modulePx(WidgetCanvas.render(widget, config(NORMAL), 1072, 1394));
        assertThat(small).isGreaterThanOrEqualTo(WifiQrWidget.MIN_MODULE_PX);
        assertThat(large).isGreaterThan(small * 2);
    }

    @Test
    void renderingIsDeterministic() {
        BufferedImage first = WidgetCanvas.render(widget, "{\"network\":\"2\",\"showPassword\":true}", 700, 400);
        BufferedImage second = WidgetCanvas.render(widget, "{\"network\":\"2\",\"showPassword\":true}", 700, 400);
        assertThat(GrayImages.toPng(second)).isEqualTo(GrayImages.toPng(first));
    }

    // ---- notices -----------------------------------------------------------------------------------

    @Test
    void tooSmallForThreePixelsPerModuleIsANoticeInsteadOfAnUnreadableCode() {
        int total = WifiQr.encode(credentials(NORMAL).payload()).sizeWithQuietZone();
        BufferedImage tiny = WidgetCanvas.render(widget, config(NORMAL), 3 * total - 1, 400);
        assertThat(QrDecoder.tryDecode(tiny)).isEmpty();
        assertThat(inkCount(tiny)).as("the notice is drawn").isPositive();

        BufferedImage justEnough = WidgetCanvas.render(widget, config(NORMAL), 3 * total, 3 * total);
        assertThat(QrDecoder.decode(justEnough).text()).isEqualTo(credentials(NORMAL).payload());
    }

    @Test
    void aDeletedOrUnchosenNetworkIsAFriendlyNoticeNeverACrash() {
        // a deleted network: the stored id is no option any more and resolves to "none"
        BufferedImage deleted = WidgetCanvas.render(widget, "{\"network\":\"99\"}", 536, 344);
        assertThat(QrDecoder.tryDecode(deleted)).isEmpty();
        assertThat(inkCount(deleted)).isPositive();
        // not chosen yet
        BufferedImage none = WidgetCanvas.render(widget, "{}", 536, 344);
        assertThat(inkCount(none)).isPositive();
        assertThat(GrayImages.toPng(deleted)).isEqualTo(GrayImages.toPng(none));
        // no network at all
        WifiQrWidget empty = new WifiQrWidget(WifiDemoData.of(Map.of()));
        assertThat(GrayImages.toPng(WidgetCanvas.render(empty, "{}", 536, 344)))
                .isNotEqualTo(GrayImages.toPng(none));
        // deleted between the config resolution and the read (race): the same notice
        WifiQrWidget racing = new WifiQrWidget(new WifiNetworks() {
            @Override
            public List<WifiNetwork> networks() {
                return WifiDemoData.of(NETWORKS).networks();
            }

            @Override
            public CredentialsLookup credentials(long id) {
                return new CredentialsLookup.Missing();
            }
        });
        assertThat(GrayImages.toPng(WidgetCanvas.render(racing, config(NORMAL), 536, 344)))
                .isEqualTo(GrayImages.toPng(none));
    }

    @Test
    void anUnreadablePasswordOrAFailingDatabaseIsAnErrorBox() {
        WifiQrWidget unreadable = new WifiQrWidget(new WifiNetworks() {
            @Override
            public List<WifiNetwork> networks() {
                return WifiDemoData.of(NETWORKS).networks();
            }

            @Override
            public CredentialsLookup credentials(long id) {
                return new CredentialsLookup.Unreadable();
            }
        });
        BufferedImage image = WidgetCanvas.render(unreadable, config(NORMAL), 536, 344);
        assertThat(QrDecoder.tryDecode(image)).isEmpty();
        assertThat(inkCount(image)).isPositive();

        WifiQrWidget failing = new WifiQrWidget(new WifiNetworks() {
            @Override
            public List<WifiNetwork> networks() {
                throw new IllegalStateException("database down");
            }

            @Override
            public CredentialsLookup credentials(long id) {
                throw new IllegalStateException("database down");
            }
        });
        assertThat(failing.configSchema().field(WifiQrWidget.NETWORK).orElseThrow().options()).hasSize(1);
        BufferedImage down = WidgetCanvas.render(failing, config(NORMAL), 536, 344);
        assertThat(inkCount(down)).isPositive();
    }

    @Test
    void theConfigurationHoldsOnlyTheNetworkIdNeverASecret() {
        String schema = widget.configSchema().toJson().toString();
        assertThat(schema).contains("\"key\":\"network\"", "Gäste-WLAN (Inkboard-Gast)", "\"value\":\"1\"")
                .doesNotContain("Sonnenschein-2026", "nur-fuer-gaeste", "abcde");
        assertThat(widget.configSchema().defaults().toString()).isEqualTo(
                "{\"network\":\"\",\"caption\":\"\",\"showSsid\":true,\"showPassword\":false,\"showHint\":true,"
                        + "\"layout\":\"auto\"}");
        assertThat(widget.id()).isEqualTo("wifi.qr");
        assertThat(widget.name().get(Locale.GERMAN)).isEqualTo("WLAN-QR-Code");
        assertThat(widget.name().get(Locale.ENGLISH)).isEqualTo("Wi-Fi QR code");
    }

    // ---- through the core's page renderer (the Kindle endpoint's), also turned by 90° ------------------

    @ParameterizedTest
    @ValueSource(ints = {0, 90})
    void thePageOfTheKindleEndpointDecodes(int rotation) {
        PageRenderer renderer = new PageRenderer(registry());
        TargetData target = new TargetData("Flur", TargetData.DEFAULT_WIDTH, TargetData.DEFAULT_HEIGHT, rotation,
                TargetData.DEFAULT_GRAY_LEVELS, "de-DE", "Europe/Berlin", null, null,
                TargetData.DEFAULT_REFRESH_SECONDS, true, FooterSettings.DEFAULT.corner().id(), false);
        var ctx = RenderService.context(target, 80, false, null, Clock.fixed(WidgetCanvas.AT, ZoneOffset.UTC));
        List<WidgetData> widgets = List.of(
                new WidgetData("w1", WifiQrWidget.ID, 0, 0, 6, 4, config(SPECIAL)),
                new WidgetData("w2", "wifi.qr", 6, 0, 6, 4, "{\"network\":\"7\"}"));
        byte[] png = GrayImages.toPng(renderer.renderPage(widgets, ctx, FooterSettings.DEFAULT));

        BufferedImage image = QrDecoder.image(png);
        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(image.getHeight()).isEqualTo(1448);
        assertThat(image.getType()).isEqualTo(BufferedImage.TYPE_BYTE_GRAY);
        assertThat(QrDecoder.decode(image).text()).isEqualTo(credentials(SPECIAL).payload());
    }

    private ModuleRegistry registry() {
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), new WifiModule()),
                List.of(widget), location -> true);
        assertThat(result.problems()).isEmpty();
        return new ModuleRegistry(result.catalog());
    }

    // ---- helpers -----------------------------------------------------------------------------------

    private static int gray(BufferedImage image, int x, int y) {
        return image.getRaster().getSample(x, y, 0);
    }

    private static int inkCount(BufferedImage image) {
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (gray(image, x, y) < 128) {
                    count++;
                }
            }
        }
        return count;
    }

    /** Pixels per module of the code: the length of the top edge of its top-left finder pattern / 7. */
    private static int modulePx(BufferedImage image) {
        // the top-left finder's corner: the dark pixel with the smallest x + y
        int best = Integer.MAX_VALUE;
        int bx = -1;
        int by = -1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (gray(image, x, y) == 0 && x + y < best && isFinderCorner(image, x, y)) {
                    best = x + y;
                    bx = x;
                    by = y;
                }
            }
        }
        int run = 0;
        while (gray(image, bx + run, by) == 0) {
            run++;
        }
        return run / 7;
    }

    /** A dark pixel with white above and to the left, and a dark run to the right of at least 21 px. */
    private static boolean isFinderCorner(BufferedImage image, int x, int y) {
        if (x == 0 || y == 0 || gray(image, x - 1, y) != 255 || gray(image, x, y - 1) != 255) {
            return false;
        }
        for (int i = 0; i < 21; i++) {
            if (x + i >= image.getWidth() || gray(image, x + i, y) != 0) {
                return false;
            }
        }
        return true;
    }
}
