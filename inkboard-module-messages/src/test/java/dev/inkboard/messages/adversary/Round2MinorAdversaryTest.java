package dev.inkboard.messages.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.doc.DocumentParser;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.render.Glyphs;
import jakarta.json.Json;
import java.io.StringReader;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M6b round 2 (MINOR; fixed in round 2, the opt-in was removed).
 */
class Round2MinorAdversaryTest {

    /**
     * DocumentParser.capMarks resets its per-cluster mark counter on every code point that is not a
     * combining mark, including the kept ignorables U+FE0F (variation selector) and U+200D (ZWJ).
     * Those are grapheme-extending, so "a" + (4 x U+0301 + U+FE0F) x 20 is ONE grapheme cluster with
     * 79 combining marks after parsing, and no combining_marks_trimmed warning is raised. The
     * renderer's own cap (Glyphs) still limits the drawn marks, but the stored canonical form and the
     * web UI (which renders the model as DOM text) keep the zalgo tower, contrary to the documented rule
     * "at most 4 per grapheme cluster; the parser drops further marks and the API warns".
     * Expected: at most 4 combining marks per grapheme cluster in the parsed document, trimmed flag set.
     */
    @Test
    void ignorablesInsideAClusterDoNotResetTheMarkCap() {
        for (String separator : new String[] {"\\ufe0f", "\\u200d"}) {
            String unit = "\\u0301\\u0301\\u0301\\u0301" + separator;
            String json = "{\"paragraphs\":[{\"runs\":[{\"text\":\"a" + unit.repeat(20) + "\"}]}]}";
            boolean[] trimmed = new boolean[1];
            RichDocument doc = DocumentParser.parse(Json.createReader(new StringReader(json)).readValue(), "c", trimmed);
            String text = doc.paragraphs().getFirst().text();
            int max = 0;
            for (String cluster : Glyphs.clusters(text)) {
                max = Math.max(max, (int) cluster.codePoints().filter(DocumentParser::isCombiningMark).count());
            }
            assertThat(max).as("marks in one cluster, separator %s", separator)
                    .isLessThanOrEqualTo(DocumentParser.MAX_COMBINING_MARKS);
            assertThat(trimmed[0]).as("combining_marks_trimmed warning, separator %s", separator).isTrue();
        }
    }
}
