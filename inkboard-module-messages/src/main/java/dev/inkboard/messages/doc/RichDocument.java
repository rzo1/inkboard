package dev.inkboard.messages.doc;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import java.util.List;

/**
 * The content of a message: paragraphs of styled runs. Never HTML. Instances come from
 * {@link DocumentParser} (validated and normalized) or are built in code.
 *
 * <p>JSON form (canonical: defaults are left out, the parser accepts them explicitly as well):
 * <pre>
 * {"version": 1, "paragraphs": [
 *   {"align": "center", "runs": [{"text": "Hallo ", "size": "XL"}, {"text": "Anna", "bold": true, "size": "XL"}]},
 *   {"bullet": true, "runs": [{"text": "Zähne putzen", "italic": true, "underline": true}]},
 *   {"runs": []}
 * ]}
 * </pre>
 * Paragraph keys: {@code align} ({@code left|center|right}, default left), {@code bullet} (default
 * false), {@code runs}. Run keys: {@code text} (a {@code \n} is a line break), {@code bold},
 * {@code italic}, {@code underline} (default false), {@code size} ({@code S|M|L|XL}, default M).
 */
public record RichDocument(List<Paragraph> paragraphs) {

    /** Version of the JSON form. */
    public static final int VERSION = 1;

    public static final RichDocument EMPTY = new RichDocument(List.of());

    public RichDocument {
        paragraphs = List.copyOf(paragraphs);
    }

    public static RichDocument of(Paragraph... paragraphs) {
        return new RichDocument(List.of(paragraphs));
    }

    /** A document of plain paragraphs, one per line of {@code text}. */
    public static RichDocument plain(String text, Align align, TextSize size) {
        return new RichDocument(text.lines()
                .map(line -> new Paragraph(align, false, line.isEmpty() ? List.of()
                        : List.of(new Run(line, false, false, false, size))))
                .toList());
    }

    /** All text, paragraphs separated by line feeds. */
    public String plainText() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < paragraphs.size(); i++) {
            if (i > 0) {
                text.append('\n');
            }
            text.append(paragraphs.get(i).text());
        }
        return text.toString();
    }

    /** True if nothing visible would be drawn. */
    public boolean isBlank() {
        return !DocumentText.hasVisible(plainText());
    }

    /** The same document with every paragraph aligned the same way. */
    public RichDocument withAlign(Align align) {
        return new RichDocument(paragraphs.stream().map(paragraph -> paragraph.withAlign(align)).toList());
    }

    public JsonObject toJson() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (Paragraph paragraph : paragraphs) {
            JsonObjectBuilder json = Json.createObjectBuilder();
            if (paragraph.align() != Align.LEFT) {
                json.add("align", paragraph.align().wire());
            }
            if (paragraph.bullet()) {
                json.add("bullet", true);
            }
            JsonArrayBuilder runs = Json.createArrayBuilder();
            for (Run run : paragraph.runs()) {
                JsonObjectBuilder r = Json.createObjectBuilder().add("text", run.text());
                if (run.bold()) {
                    r.add("bold", true);
                }
                if (run.italic()) {
                    r.add("italic", true);
                }
                if (run.underline()) {
                    r.add("underline", true);
                }
                if (run.size() != TextSize.M) {
                    r.add("size", run.size().wire());
                }
                runs.add(r);
            }
            array.add(json.add("runs", runs));
        }
        return Json.createObjectBuilder().add("version", VERSION).add("paragraphs", array).build();
    }

    @Override
    public String toString() {
        return toJson().toString();
    }
}
