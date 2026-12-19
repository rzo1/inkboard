package dev.inkboard.messages.render;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.DocumentParser;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.doc.TextSize;
import dev.inkboard.messages.render.RichTextRenderer.Options;
import dev.inkboard.messages.render.RichTextRenderer.VerticalAlign;
import java.awt.Rectangle;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Long words of every shape lay out in bounded time and never leave their area. */
class LongWordLayoutTest {

    private static final Rectangle AREA = new Rectangle(20, 20, 300, 260);

    private static long render(RichDocument document, Locale locale) {
        long start = System.nanoTime();
        Canvas canvas = Canvas.render(340, 300, AREA, document,
                new Options(40, 12, null, VerticalAlign.TOP, locale));
        long millis = (System.nanoTime() - start) / 1_000_000;
        Rectangle ink = canvas.inkBounds();
        if (ink != null) {
            assertThat(AREA.contains(ink)).as("ink %s inside %s", ink, AREA).isTrue();
        }
        return millis;
    }

    @Test
    void wordsOfSymbolsPunctuationMixedStylesAndShortRunsStayFast() {
        int max = DocumentParser.MAX_CHARACTERS;
        for (String word : List.of("-".repeat(max), "ab/".repeat(max / 3), "Ärger".repeat(max / 5),
                "https://example.org/" + "x1y2".repeat((max - 20) / 4), "★♥".repeat(max / 2))) {
            RichDocument plain = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(word)));
            assertThat(render(plain, Locale.GERMANY)).as("%s...", word.substring(0, 8)).isLessThan(2000);
        }
        String half = "Weihnachtsmarktbesuchsplanungsausschuss".repeat(26).substring(0, 990);
        RichDocument mixed = RichDocument.of(Paragraph.of(Align.CENTER,
                new Run(half, true, true, true, TextSize.XL), new Run(half, false, true, false, TextSize.S)));
        assertThat(render(mixed, Locale.UK)).isLessThan(2000);
    }

    @Test
    void aWordOfAtMost64LettersIsStillHyphenated() {
        Canvas canvas = Canvas.render(260, 400, new Rectangle(0, 0, 240, 400),
                RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("Donaudampfschifffahrtsgesellschaft"))),
                new Options(40, 40, null, VerticalAlign.TOP, Locale.GERMANY));
        assertThat(canvas.result.lines()).isGreaterThan(1);
        assertThat(canvas.result.truncated()).isFalse();
    }
}
