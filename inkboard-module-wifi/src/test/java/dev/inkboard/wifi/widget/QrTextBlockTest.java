package dev.inkboard.wifi.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.render.GrayImages;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.wifi.demo.WifiDemoData;
import dev.inkboard.wifi.qr.WifiCredentials;
import dev.inkboard.wifi.qr.WifiSecurity;
import dev.inkboard.wifi.testsupport.QrDecoder;
import dev.inkboard.wifi.widget.QrTextBlock.Entry;
import dev.inkboard.wifi.widget.QrTextBlock.LiteralLine;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A password a guest has to type: spaces are visible, line breaks avoid spaces and are marked. */
class QrTextBlockTest {

    private final RenderContext ctx = WidgetCanvas.context(Locale.GERMANY);

    private static Graphics2D graphics() {
        Graphics2D g = GrayImages.create(1, 1).createGraphics();
        TextPainter.applyHints(g);
        return g;
    }

    private Font valueFont() {
        return ctx.fonts().bold(Math.round(ctx.px(32)));
    }

    @Test
    void aLiteralBreakNeverFallsNextToASpaceAndEveryBrokenLineIsMarked() {
        Graphics2D g = graphics();
        FontMetrics metrics = g.getFontMetrics(valueFont());
        String password = "ab cd ef gh ij kl mn op qr st";
        for (int width = 120; width <= 400; width += 7) {
            List<LiteralLine> lines = QrTextBlock.breakLiteral(password, metrics, width);
            assertThat(lines).as("width %d", width).isNotNull();
            assertThat(lines.stream().map(LiteralLine::text).reduce("", String::concat)).isEqualTo(password);
            for (int i = 0; i < lines.size(); i++) {
                LiteralLine line = lines.get(i);
                boolean last = i == lines.size() - 1;
                assertThat(line.continues()).as("width %d line %d", width, i).isEqualTo(!last);
                int drawn = QrTextBlock.literalWidth(metrics, line.text())
                        + (line.continues() ? QrTextBlock.markerWidth(metrics) : 0);
                assertThat(drawn).as("width %d line %d", width, i).isLessThanOrEqualTo(width);
                if (!last) {
                    assertThat(line.text()).as("width %d line %d", width, i).doesNotEndWith(" ");
                    assertThat(lines.get(i + 1).text()).as("width %d line %d", width, i + 1).doesNotStartWith(" ");
                }
            }
        }
        g.dispose();
    }

    @Test
    void aValueThatFitsIsOneUnmarkedLine() {
        Graphics2D g = graphics();
        assertThat(QrTextBlock.breakLiteral("Sonnen schein", g.getFontMetrics(valueFont()), 1000))
                .containsExactly(new LiteralLine("Sonnen schein", false));
        g.dispose();
    }

    @Test
    void aSpaceIsDrawnAsAVisibleBoxOnTheBaseline() {
        Graphics2D g = graphics();
        FontMetrics labelMetrics = g.getFontMetrics(ctx.fonts().regular(Math.round(ctx.px(22))));
        FontMetrics valueMetrics = g.getFontMetrics(valueFont());
        g.dispose();
        int slot = QrTextBlock.spaceSlot(valueMetrics);
        assertThat(slot).isGreaterThan(valueMetrics.charWidth(' '));

        int baseline = labelMetrics.getHeight() + valueMetrics.getAscent();
        int from = TextPainter.width(valueMetrics, "aaaaaaaa");
        BufferedImage withSpace = paint("aaaaaaaa bbbbbbbb");
        assertThat(darkPixels(withSpace, from + slot / 4, from + slot - slot / 4, baseline - 3, baseline))
                .as("the bottom of the open box where the space is").isPositive();
        // a plain space would leave that spot blank: same text with the space drawn by the font
        BufferedImage plain = paintPlain("aaaaaaaa bbbbbbbb");
        assertThat(darkPixels(plain, from + 1, from + valueMetrics.charWidth(' ') - 1, baseline - 3, baseline))
                .isZero();
    }

    @Test
    void theWidgetDrawsALongPasswordWithSpacesAndTheCodeStillScans() {
        String password = "ein langes Passwort mit vielen Leerzeichen 2026";
        WifiQrWidget widget = new WifiQrWidget(WifiDemoData.of(Map.of(1L, new WifiDemoData.Entry("Gäste",
                new WifiCredentials("Gast", WifiSecurity.WPA, password, false)))));
        BufferedImage image = WidgetCanvas.render(widget, "{\"network\":\"1\",\"showPassword\":true}", 500, 900);
        assertThat(QrDecoder.decode(image).text()).isEqualTo("WIFI:T:WPA;S:Gast;P:" + password + ";;");
    }

    private BufferedImage paint(String password) {
        return paint(Entry.literal("Passwort", password, 5));
    }

    private BufferedImage paintPlain(String password) {
        return paint(Entry.field("Passwort", password, 5));
    }

    private BufferedImage paint(Entry entry) {
        Graphics2D g = graphics();
        QrTextBlock block = QrTextBlock.layout(g, ctx, List.of(entry), 1.0, 1000);
        g.dispose();
        assertThat(block).isNotNull();
        BufferedImage image = GrayImages.create(1000, block.height() + 10);
        Graphics2D paint = image.createGraphics();
        paint.setColor(ctx.palette().white());
        paint.fillRect(0, 0, image.getWidth(), image.getHeight());
        block.paint(paint, 0, 0, 1000, TextPainter.Align.LEFT);
        paint.dispose();
        return image;
    }

    private static int darkPixels(BufferedImage image, int x0, int x1, int y0, int y1) {
        int count = 0;
        for (int y = Math.max(0, y0); y <= Math.min(image.getHeight() - 1, y1); y++) {
            for (int x = Math.max(0, x0); x < Math.min(image.getWidth(), x1); x++) {
                if (image.getRaster().getSample(x, y, 0) < 200) {
                    count++;
                }
            }
        }
        return count;
    }
}
