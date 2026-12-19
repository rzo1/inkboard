package dev.inkboard.messages.render;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.DocumentParser;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.render.RichTextRenderer.Options;
import dev.inkboard.messages.render.RichTextRenderer.VerticalAlign;
import java.awt.Rectangle;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * ADVERSARY M9: a message that is one long word (allowed: 2000 characters without a space, e.g. a pasted
 * URL or a compound repeated) makes the hyphenating wrap cubic. {@code wrap} calls {@code hyphenSplit} on the
 * whole rest of the word for every line; {@code hyphenSplit} walks the pattern points from the end and measures
 * a fresh probe line (O(word)) for each point until one fits. Per layout pass that is O(lines x points x word),
 * and shrink-to-fit runs a dozen passes plus the bisection. The render path of the Kindle endpoint (and every
 * editor preview) blocks for that time.
 *
 * <p>Expected: a valid message renders in well under a second (limit here: 2 s, generous for CI).
 */
class M9LongWordRenderTimeAdversaryTest {

    @Test
    void aMaximalOneWordMessageRendersQuickly() {
        String word = "Donaudampfschifffahrtsgesellschaftskapitaensmuetze".repeat(40)
                .substring(0, DocumentParser.MAX_CHARACTERS);
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(word)));
        Options options = new Options(40, 16, null, VerticalAlign.CENTER, Locale.GERMANY);
        long start = System.nanoTime();
        Canvas.render(500, 400, new Rectangle(0, 0, 500, 400), document, options);
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertThat(millis).as("render time of a 2000-letter word in a 500x400 widget, ms").isLessThan(2000);
    }
}
