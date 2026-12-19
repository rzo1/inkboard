package dev.inkboard.messages.doc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.messages.doc.DocumentParser.InvalidDocumentException;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The strict whitelist parser of the document model, including adversarial input. */
class DocumentParserTest {

    static JsonValue json(String text) {
        try (JsonReader reader = Json.createReader(new StringReader(text))) {
            return reader.readValue();
        }
    }

    static RichDocument parse(String text) {
        return DocumentParser.parse(json(text), "content");
    }

    static List<String> problems(JsonValue value) {
        try {
            DocumentParser.parse(value, "content");
        } catch (InvalidDocumentException e) {
            return e.problems();
        }
        throw new AssertionError("expected a problem");
    }

    static List<String> problems(String text) {
        return problems(json(text));
    }

    @Test
    void everyStyleSurvivesTheRoundTrip() {
        String canonical = "{\"version\":1,\"paragraphs\":["
                + "{\"align\":\"center\",\"runs\":[{\"text\":\"Hallo \",\"size\":\"XL\"},"
                + "{\"text\":\"Anna\",\"bold\":true,\"size\":\"XL\"}]},"
                + "{\"bullet\":true,\"runs\":[{\"text\":\"kursiv\",\"italic\":true},{\"text\":\" unter\",\"underline\":true},"
                + "{\"text\":\" klein\",\"size\":\"S\"},{\"text\":\" groß\\nZeile 2\",\"size\":\"L\"}]},"
                + "{\"align\":\"right\",\"runs\":[]}]}";

        RichDocument document = parse(canonical);

        assertThat(document.toJson().toString()).isEqualTo(canonical);
        assertThat(document.paragraphs()).hasSize(3);
        Paragraph first = document.paragraphs().get(0);
        assertThat(first.align()).isEqualTo(Align.CENTER);
        assertThat(first.runs().get(1)).isEqualTo(new Run("Anna", true, false, false, TextSize.XL));
        Paragraph second = document.paragraphs().get(1);
        assertThat(second.bullet()).isTrue();
        assertThat(second.runs()).extracting(Run::italic).containsExactly(true, false, false, false);
        assertThat(second.runs()).extracting(Run::underline).containsExactly(false, true, false, false);
        assertThat(second.runs()).extracting(Run::size).containsExactly(TextSize.M, TextSize.M, TextSize.S, TextSize.L);
        assertThat(second.runs().get(3).text()).isEqualTo(" groß\nZeile 2");
        assertThat(document.paragraphs().get(2).runs()).isEmpty();
    }

    @Test
    void explicitDefaultsAreAcceptedAndDroppedInTheCanonicalForm() {
        RichDocument document = parse("{\"paragraphs\":[{\"align\":\"left\",\"bullet\":false,\"runs\":"
                + "[{\"text\":\"x\",\"bold\":false,\"italic\":false,\"underline\":false,\"size\":\"M\"}]}]}");
        assertThat(document.toJson().toString()).isEqualTo("{\"version\":1,\"paragraphs\":[{\"runs\":[{\"text\":\"x\"}]}]}");
    }

    @Test
    void neighbouringRunsOfTheSameStyleAreMergedAndEmptyRunsDropped() {
        RichDocument document = parse("{\"paragraphs\":[{\"runs\":[{\"text\":\"a\",\"bold\":true},"
                + "{\"text\":\"\"},{\"text\":\"b\",\"bold\":true},{\"text\":\"\\u200b\"},{\"text\":\"c\"}]}]}");
        assertThat(document.paragraphs().getFirst().runs())
                .containsExactly(new Run("ab", true, false, false, TextSize.M), Run.plain("c"));
    }

    @Test
    void unknownKeysAreRejectedOnEveryLevel() {
        assertThat(problems("{\"paragraphs\":[],\"html\":\"<b>x</b>\"}")).containsExactly("content.html: unknown key");
        assertThat(problems("{\"paragraphs\":[{\"runs\":[],\"style\":\"color:red\"}]}"))
                .containsExactly("content.paragraphs[0].style: unknown key");
        assertThat(problems("{\"paragraphs\":[{\"runs\":[{\"text\":\"x\",\"style\":\"font-size:900px\"}]}]}"))
                .containsExactly("content.paragraphs[0].runs[0].style: unknown key");
        assertThat(problems("{\"paragraphs\":[{\"runs\":[{\"text\":\"x\",\"href\":\"javascript:alert(1)\"}]}]}"))
                .containsExactly("content.paragraphs[0].runs[0].href: unknown key");
    }

    @Test
    void wrongTypesAndValuesAreRejected() {
        assertThat(problems("\"<p>Hallo</p>\"")).containsExactly("content: must be an object {version, paragraphs}");
        assertThat(problems("{\"paragraphs\":{}}")).containsExactly("content.paragraphs: must be an array");
        assertThat(problems("{\"version\":2,\"paragraphs\":[]}")).containsExactly("content.version: must be 1");
        assertThat(problems("{\"paragraphs\":[{\"runs\":[{\"text\":\"x\",\"bold\":\"yes\"}]}]}"))
                .containsExactly("content.paragraphs[0].runs[0].bold: must be true or false");
        assertThat(problems("{\"paragraphs\":[{\"runs\":[{\"text\":\"x\",\"size\":\"XXL\"}]}]}"))
                .containsExactly("content.paragraphs[0].runs[0].size: must be S, M, L or XL");
        assertThat(problems("{\"paragraphs\":[{\"align\":\"justify\",\"runs\":[]}]}"))
                .containsExactly("content.paragraphs[0].align: must be left, center or right");
        assertThat(problems("{\"paragraphs\":[{\"runs\":[{\"text\":42}]}]}"))
                .containsExactly("content.paragraphs[0].runs[0].text: must be a string");
        assertThat(problems("{\"paragraphs\":[[\"x\"]]}"))
                .containsExactly("content.paragraphs[0]: must be an object {align, bullet, runs}");
    }

    @Test
    void htmlInTheTextStaysPlainText() {
        // the model has no markup: a script tag is just characters that are drawn as they are
        RichDocument document = parse("{\"paragraphs\":[{\"runs\":[{\"text\":\"<script>alert(1)</script><img src=x onerror=alert(1)>\"}]}]}");
        assertThat(document.plainText()).isEqualTo("<script>alert(1)</script><img src=x onerror=alert(1)>");
    }

    @Test
    void deepNestingIsRefusedAtTheFirstUnexpectedLevel() {
        JsonValue deep = Json.createValue("x");
        for (int i = 0; i < 20_000; i++) {
            deep = Json.createObjectBuilder().add("a", deep).build();
        }
        JsonObject document = Json.createObjectBuilder().add("paragraphs", Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("runs", Json.createArrayBuilder()
                        .add(Json.createObjectBuilder().add("text", deep))))).build();

        assertThat(problems(document)).containsExactly("content.paragraphs[0].runs[0].text: must be a string");
        JsonValue nestedArrays = Json.createArrayBuilder().build();
        for (int i = 0; i < 20_000; i++) {
            nestedArrays = Json.createArrayBuilder().add(nestedArrays).build();
        }
        assertThat(problems(Json.createObjectBuilder().add("paragraphs", nestedArrays).build()))
                .containsExactly("content.paragraphs[0]: must be an object {align, bullet, runs}");
    }

    @Test
    void limitsOfParagraphsRunsAndCharacters() {
        JsonArrayBuilder paragraphs = Json.createArrayBuilder();
        for (int i = 0; i <= DocumentParser.MAX_PARAGRAPHS; i++) {
            paragraphs.add(Json.createObjectBuilder().add("runs", Json.createArrayBuilder()));
        }
        assertThat(problems(Json.createObjectBuilder().add("paragraphs", paragraphs).build()))
                .containsExactly("content.paragraphs: at most 100 paragraphs");

        JsonArrayBuilder runs = Json.createArrayBuilder();
        for (int i = 0; i <= DocumentParser.MAX_RUNS; i++) {
            runs.add(Json.createObjectBuilder().add("text", "x").add("bold", i % 2 == 0));
        }
        assertThat(problems(Json.createObjectBuilder().add("paragraphs", Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("runs", runs))).build()))
                .containsExactly("content.paragraphs: at most 500 runs in all");

        String exactly = "ä".repeat(DocumentParser.MAX_CHARACTERS);
        assertThat(DocumentParser.parse(single(exactly), "content").plainText()).hasSize(2000);
        assertThat(problems(single(exactly + "x"))).containsExactly("content: at most 2000 characters");
        // 2001 characters over two paragraphs: the separating line break counts
        JsonObject two = Json.createObjectBuilder().add("paragraphs", Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("runs", Json.createArrayBuilder()
                        .add(Json.createObjectBuilder().add("text", "a".repeat(1000)))))
                .add(Json.createObjectBuilder().add("runs", Json.createArrayBuilder()
                        .add(Json.createObjectBuilder().add("text", "b".repeat(1000)))))).build();
        assertThat(problems(two)).containsExactly("content: at most 2000 characters");
        // huge input is refused before normalization
        assertThat(problems(single("x".repeat(1_000_000)))).containsExactly("content.paragraphs[0].runs[0].text: too long");
    }

    @Test
    void manyUnknownKeysGiveAShortAnswer() {
        jakarta.json.JsonObjectBuilder object = Json.createObjectBuilder().add("paragraphs", Json.createArrayBuilder());
        for (int i = 0; i < 10_000; i++) {
            object.add("k" + i, i);
        }
        assertThat(problems(object.build())).hasSize(20);
    }

    @Test
    void invalidUtf16IsRejected() {
        assertThat(problems(single("ab\uD800cd"))).singleElement().asString().contains("unpaired surrogate");
        assertThat(problems(single("ab\uDC00"))).singleElement().asString().contains("unpaired surrogate");
        // through the JSON parser as well (escaped lone surrogate)
        assertThat(problems("{\"paragraphs\":[{\"runs\":[{\"text\":\"x\\ud83dy\"}]}]}")).singleElement().asString()
                .contains("unpaired surrogate");
    }

    @Test
    void bidiControlsAreRejectedButRightToLeftLettersAreText() {
        assertThat(problems(single("gnp.exe\u202Etxt"))).singleElement().asString().contains("U+202E");
        assertThat(problems(single("a\u2067b"))).singleElement().asString().contains("U+2067");
        assertThat(problems(single("a\u200Fb"))).singleElement().asString().contains("U+200F");
        assertThat(DocumentParser.parse(single("שלום"), "content").plainText()).isEqualTo("שלום");
    }

    @Test
    void controlAndInvisibleFormatCharactersAreStrippedJoinersKept() {
        assertThat(DocumentParser.parse(single("a\u0000b\u0007c\u001bd\u007fe\u0085f"), "content").plainText())
                .isEqualTo("abcdef");
        assertThat(DocumentParser.parse(single("a\tb\r\nc\rd\u2028e"), "content").plainText())
                .isEqualTo("a b\nc\nd\ne");
        assertThat(DocumentParser.parse(single("zero\u200Bwidth\u2060joiner\uFEFF\u00ADx"), "content").plainText())
                .isEqualTo("zerowidthjoinerx");
        // ZWJ sequences (family emoji) keep their joiners
        assertThat(DocumentParser.parse(single("👨\u200D👩\u200D👧"), "content").plainText())
                .isEqualTo("👨\u200D👩\u200D👧");
        assertThat(problems(single("\uE000"))).singleElement().asString().contains("private-use");
        assertThat(problems(single("\uFFFE"))).singleElement().asString().contains("noncharacter");
    }

    @Test
    void textIsNormalizedToNfc() {
        assertThat(DocumentParser.parse(single("Gru\u0308\u00DFe a\u0308"), "content").plainText())
                .isEqualTo("Grüße ä");
    }

    @Test
    void blankDocuments() {
        assertThat(parse("{\"paragraphs\":[]}").isBlank()).isTrue();
        assertThat(DocumentParser.parse(single(" \n\u200B\u3000"), "content").isBlank()).isTrue();
        assertThat(DocumentParser.parse(single("♥"), "content").isBlank()).isFalse();
    }

    @Test
    void problemsCarryTheFieldPath() {
        assertThatThrownBy(() -> parse("{\"paragraphs\":[{\"runs\":[{\"text\":\"x\"},{\"txt\":\"y\"}]}]}"))
                .isInstanceOf(InvalidDocumentException.class)
                .hasMessageContaining("content.paragraphs[0].runs[1].txt: unknown key")
                .hasMessageContaining("content.paragraphs[0].runs[1].text: must be a string");
    }

    static JsonObject single(String text) {
        return Json.createObjectBuilder().add("paragraphs", Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("runs", Json.createArrayBuilder()
                        .add(Json.createObjectBuilder().add("text", text))))).build();
    }
}
