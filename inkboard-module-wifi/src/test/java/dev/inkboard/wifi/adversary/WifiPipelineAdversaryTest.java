package dev.inkboard.wifi.adversary;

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
import dev.inkboard.wifi.qr.WifiSecurity;
import dev.inkboard.wifi.testsupport.QrDecoder;
import dev.inkboard.wifi.widget.WifiQrWidget;
import java.awt.image.BufferedImage;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Adversary: the Kindle page pipeline at the rotations, gray levels and resolutions the existing tests leave out
 * (180, 270; 2 and 4 grays; 600x800 and 758x1024 devices; the widget at its minimum size 2x2; a payload with every
 * escaped character). Passes on the reviewed branch: kept as regression coverage.
 */
class WifiPipelineAdversaryTest {

    private static final WifiCredentials LONG = new WifiCredentials("Ä;,:\"\\ Gäste-Netz mit Umlauten 1",
            WifiSecurity.WPA, "p;a,s:s\"w\\ord 1 mit Leerzeichen", true);

    private final WifiQrWidget widget = new WifiQrWidget(WifiDemoData.of(Map.of(1L, new Entry("Gast", LONG))));

    @ParameterizedTest
    @CsvSource({
            "1072,1448,180,16,0,0,6,4", "1072,1448,270,16,0,0,6,4", "1072,1448,0,2,0,0,6,4",
            "1072,1448,90,4,6,0,6,4", "600,800,0,16,0,0,6,6", "758,1024,270,16,0,0,12,8",
            "1072,1448,0,16,0,0,6,4", "1072,1448,0,16,0,0,12,16", "1072,1448,0,16,10,0,2,2"})
    void decodesThroughThePipeline(int width, int height, int rotation, int grays, int x, int y, int w, int h) {
        PageRenderer renderer = new PageRenderer(registry());
        TargetData target = new TargetData("Flur", width, height, rotation, grays, "en-GB", "Europe/Berlin", null,
                null, TargetData.DEFAULT_REFRESH_SECONDS, true, FooterSettings.DEFAULT.corner().id(), false);
        var ctx = RenderService.context(target, 80, false, null,
                Clock.fixed(Instant.parse("2026-12-19T15:00:00Z"), ZoneOffset.UTC));
        byte[] png = GrayImages.toPng(renderer.renderPage(List.of(new WidgetData("w1", WifiQrWidget.ID, x, y, w, h,
                "{\"network\":\"1\",\"showPassword\":true}")), ctx, FooterSettings.DEFAULT));
        BufferedImage image = QrDecoder.image(png);
        assertThat(image.getWidth()).isEqualTo(width);
        assertThat(image.getHeight()).isEqualTo(height);
        TreeSet<Integer> levels = new TreeSet<>();
        for (int py = 0; py < image.getHeight(); py++) {
            for (int px = 0; px < image.getWidth(); px++) {
                levels.add(image.getRaster().getSample(px, py, 0));
            }
        }
        assertThat(levels.size()).isLessThanOrEqualTo(grays);
        assertThat(QrDecoder.tryDecode(image)).as("decodable: %sx%s rot %s grays %s at %s,%s %sx%s", width, height,
                rotation, grays, x, y, w, h).isPresent();
        assertThat(QrDecoder.decode(image).text()).isEqualTo(LONG.payload());
    }

    private ModuleRegistry registry() {
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), new WifiModule()),
                List.of(widget), location -> true);
        return new ModuleRegistry(result.catalog());
    }
}
