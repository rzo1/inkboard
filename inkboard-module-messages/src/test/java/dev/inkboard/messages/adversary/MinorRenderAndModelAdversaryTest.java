package dev.inkboard.messages.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.DocumentParser;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.doc.TextSize;
import dev.inkboard.messages.render.RichTextRenderer;
import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.render.TextPainter;
import jakarta.json.Json;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M6b round 1 (MINOR; fixed in round 1, the opt-in was removed).
 */
class MinorRenderAndModelAdversaryTest {

    /**
     * DocumentParser.java:155-157 merges neighbouring runs of equal style by plain concatenation
     * after each run was NFC-normalized on its own. "a" + "\u0308" gives the stored form
     * "a\u0308", which is not NFC: parsing the stored canonical form again yields "ä", so the
     * canonical form is not a fixed point (stored != re-parsed). Expected: parse(toJson(parse(x)))
     * equals parse(x) (normalize after merging).
     */
    @Test
    void theCanonicalFormIsAFixedPoint() {
        String input = "{\"paragraphs\":[{\"runs\":[{\"text\":\"a\"},{\"text\":\"\\u0308\"}]}]}";
        String once = DocumentParser.parse(Json.createReader(new StringReader(input)).readValue(), "c").toJson().toString();
        String twice = DocumentParser.parse(Json.createReader(new StringReader(once)).readValue(), "c").toJson().toString();
        assertThat(twice).isEqualTo(once);
    }

    /**
     * Combining-mark floods (zalgo, allowed up to 2000 code points in one cluster) are drawn as
     * font text whose marks stack far above the line ascent the layout reserved: in a 300x300 area
     * the ink reaches 200 px above the area (RichTextRenderer only accounts for horizontal overhang,
     * RichTextRenderer.java:210-225). In the pipeline the core's clip hides it at the widget edge, but
     * inside the widget the marks paint over the border/padding and other lines. Expected: no ink
     * outside the area (design rule: "The layout never draws outside its rectangle").
     */
    @Test
    void combiningMarkFloodStaysInsideTheArea() {
        RichDocument zalgo = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("a" + "\u0301".repeat(1999))));
        assertThat(inkOutside(zalgo, 300, 300, null)).isZero();
    }

    /**
     * Vector symbols at the end of a line are not part of the overhang computation (only text
     * glyphs are, RichTextRenderer.java:213): a bold S bullet line "❄ ✓ →" in a 120x90 area
     * inks the column right of the area. Expected: no ink outside the area.
     */
    @Test
    void symbolsAtTheLineEndStayInsideTheArea() {
        RichDocument doc = RichDocument.of(Paragraph.bullet(new Run("ÅÄjgf", false, true, true, TextSize.M)),
                Paragraph.bullet(new Run("❄ ✓ →", true, false, true, TextSize.S)));
        assertThat(inkOutside(doc, 120, 90, Align.LEFT)).isZero();
    }

    static int inkOutside(RichDocument doc, int w, int h, Align align) {
        BufferedImage img = new BufferedImage(w + 400, h + 400, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        TextPainter.applyHints(g);
        g.setColor(Color.BLACK);
        Rectangle area = new Rectangle(200, 200, w, h);
        RichTextRenderer.render(g, area, doc,
                new RichTextRenderer.Options(64, 16, align, RichTextRenderer.VerticalAlign.CENTER, Locale.GERMANY),
                BundledFonts.get());
        g.dispose();
        int count = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (img.getRaster().getSample(x, y, 0) < 200 && !area.contains(x, y)) {
                    count++;
                }
            }
        }
        return count;
    }
}
