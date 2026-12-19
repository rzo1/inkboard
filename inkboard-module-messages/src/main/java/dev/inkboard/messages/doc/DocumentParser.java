package dev.inkboard.messages.doc;

import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Strict whitelist parser of the JSON document model ({@link RichDocument}). Everything that is not
 * explicitly allowed is rejected: unknown keys, wrong types, other values, other nesting. The
 * structure is fixed (document → paragraphs → runs), so a deeply nested input is refused at the
 * first unexpected level without ever being walked.
 *
 * <p>Limits (checked while parsing, so huge input fails early): {@value #MAX_PARAGRAPHS}
 * paragraphs, {@value #MAX_RUNS} runs, {@value #MAX_CHARACTERS} characters (code points after
 * normalization, line breaks included; raw run text above {@value #MAX_RAW_RUN_LENGTH} UTF-16 units
 * is refused before normalization).
 *
 * <p>Normalization: text per {@link DocumentText}; runs whose text becomes empty are dropped;
 * neighbouring runs of the same style are merged.
 */
public final class DocumentParser {

    public static final int MAX_PARAGRAPHS = 100;
    public static final int MAX_RUNS = 500;
    public static final int MAX_CHARACTERS = 2000;
    static final int MAX_RAW_RUN_LENGTH = 8 * MAX_CHARACTERS;
    /**
     * Combining marks kept per grapheme cluster (counted across run boundaries); further marks are
     * dropped. Real scripts need far fewer; floods ("zalgo") would stack ink far outside the line.
     */
    public static final int MAX_COMBINING_MARKS = 4;
    /** Only the first problems are reported (an input with thousands of unknown keys gives a short answer). */
    static final int MAX_REPORTED_PROBLEMS = 20;

    private static final Set<String> DOCUMENT_KEYS = Set.of("version", "paragraphs");
    private static final Set<String> PARAGRAPH_KEYS = Set.of("align", "bullet", "runs");
    private static final Set<String> RUN_KEYS = Set.of("text", "bold", "italic", "underline", "size");

    private DocumentParser() {
    }

    /** The document is not valid; {@link #problems()} are {@code "<path>: <problem>"}. */
    public static final class InvalidDocumentException extends IllegalArgumentException {

        private static final long serialVersionUID = 1L;

        private final List<String> problems;

        InvalidDocumentException(List<String> problems) {
            this(problems.subList(0, Math.min(problems.size(), MAX_REPORTED_PROBLEMS)), true);
        }

        private InvalidDocumentException(List<String> problems, boolean trimmed) {
            super(String.join("; ", problems));
            this.problems = List.copyOf(problems);
        }

        public List<String> problems() {
            return problems;
        }
    }

    /**
     * @param value the JSON value of the document
     * @param path  field path for problem messages, for example {@code "content"}
     * @throws InvalidDocumentException with all problems found (parsing stops at the first limit)
     */
    public static RichDocument parse(JsonValue value, String path) {
        return parse(value, path, new boolean[1]);
    }

    /**
     * As {@link #parse(JsonValue, String)}; {@code marksTrimmed[0]} is set when combining marks
     * beyond {@link #MAX_COMBINING_MARKS} per cluster were dropped (the API warns about it).
     */
    public static RichDocument parse(JsonValue value, String path, boolean[] marksTrimmed) {
        List<String> problems = new ArrayList<>();
        RichDocument document = parse(value, path, problems, marksTrimmed);
        if (!problems.isEmpty()) {
            throw new InvalidDocumentException(problems);
        }
        return document;
    }

    private static RichDocument parse(JsonValue value, String path, List<String> problems, boolean[] trimmed) {
        if (!(value instanceof JsonObject object)) {
            problems.add(path + ": must be an object {version, paragraphs}");
            return null;
        }
        unknownKeys(object, DOCUMENT_KEYS, path, problems);
        JsonValue version = object.get("version");
        if (version != null && !(version instanceof JsonNumber number && number.isIntegral()
                && number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(RichDocument.VERSION)) == 0)) {
            problems.add(path + ".version: must be " + RichDocument.VERSION);
        }
        JsonValue paragraphsValue = object.get("paragraphs");
        if (!(paragraphsValue instanceof JsonArray paragraphsArray)) {
            problems.add(path + ".paragraphs: must be an array");
            return null;
        }
        if (paragraphsArray.size() > MAX_PARAGRAPHS) {
            problems.add(path + ".paragraphs: at most " + MAX_PARAGRAPHS + " paragraphs");
            return null;
        }
        int runCount = 0;
        for (JsonValue paragraph : paragraphsArray) {
            if (paragraph instanceof JsonObject p && p.get("runs") instanceof JsonArray runs) {
                runCount += runs.size();
            }
        }
        if (runCount > MAX_RUNS) {
            problems.add(path + ".paragraphs: at most " + MAX_RUNS + " runs in all");
            return null;
        }
        List<Paragraph> paragraphs = new ArrayList<>();
        int characters = 0;
        for (int i = 0; i < paragraphsArray.size(); i++) {
            String ppath = path + ".paragraphs[" + i + "]";
            Paragraph paragraph = paragraph(paragraphsArray.get(i), ppath, problems, trimmed);
            if (paragraph != null) {
                characters += DocumentText.length(paragraph.text()) + (i > 0 ? 1 : 0);
                if (characters > MAX_CHARACTERS) {
                    problems.add(path + ": at most " + MAX_CHARACTERS + " characters");
                    return null;
                }
                paragraphs.add(paragraph);
            }
        }
        return problems.isEmpty() ? new RichDocument(paragraphs) : null;
    }

    private static Paragraph paragraph(JsonValue value, String path, List<String> problems, boolean[] trimmed) {
        if (!(value instanceof JsonObject object)) {
            problems.add(path + ": must be an object {align, bullet, runs}");
            return null;
        }
        int before = problems.size();
        unknownKeys(object, PARAGRAPH_KEYS, path, problems);
        Align align = Align.LEFT;
        JsonValue alignValue = object.get("align");
        if (alignValue != null) {
            Optional<Align> parsed = alignValue instanceof JsonString text ? Align.parse(text.getString())
                    : Optional.empty();
            if (parsed.isEmpty()) {
                problems.add(path + ".align: must be left, center or right");
            } else {
                align = parsed.get();
            }
        }
        boolean bullet = bool(object, "bullet", path, problems);
        JsonValue runsValue = object.get("runs");
        if (!(runsValue instanceof JsonArray runsArray)) {
            problems.add(path + ".runs: must be an array");
            return null;
        }
        List<Run> parsed = new ArrayList<>();
        for (int i = 0; i < runsArray.size(); i++) {
            Run run = run(runsArray.get(i), path + ".runs[" + i + "]", problems);
            if (run != null) {
                parsed.add(run);
            }
        }
        return problems.size() == before ? new Paragraph(align, bullet, canonicalRuns(parsed, trimmed)) : null;
    }

    /**
     * The canonical runs: combining marks capped per cluster (across run boundaries), empty runs
     * dropped, neighbours of equal style merged, and NFC applied to the merged text, so that
     * parsing the canonical form again gives the same form (a fixed point).
     */
    static List<Run> canonicalRuns(List<Run> runs, boolean[] trimmed) {
        List<String> capped = capMarks(runs, trimmed);
        List<Run> merged = new ArrayList<>();
        for (int r = 0; r < runs.size(); r++) {
            Run run = runs.get(r);
            String text = capped.get(r);
            if (text.isEmpty()) {
                continue;
            }
            if (!merged.isEmpty() && merged.getLast().sameStyle(run)) {
                Run last = merged.removeLast();
                merged.add(last.withText(last.text() + text));
            } else {
                merged.add(run.withText(text));
            }
        }
        List<Run> result = new ArrayList<>(merged.size());
        for (Run run : merged) {
            result.add(run.withText(java.text.Normalizer.normalize(run.text(), java.text.Normalizer.Form.NFC)));
        }
        return result;
    }

    /**
     * The runs' texts with at most {@link #MAX_COMBINING_MARKS} combining marks per grapheme cluster.
     * Clusters are found on the paragraph's whole text (a cluster may span runs) with the same
     * iterator the renderer uses, so code points that extend a cluster without being marks (variation
     * selectors, ZWJ) do not reset the count.
     */
    private static List<String> capMarks(List<Run> runs, boolean[] trimmed) {
        StringBuilder all = new StringBuilder();
        for (Run run : runs) {
            all.append(run.text());
        }
        String text = all.toString();
        boolean[] drop = new boolean[text.length()];
        java.text.BreakIterator clusters = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT);
        clusters.setText(text);
        int start = clusters.first();
        for (int end = clusters.next(); end != java.text.BreakIterator.DONE; start = end, end = clusters.next()) {
            int marks = 0;
            for (int i = start; i < end; ) {
                int cp = text.codePointAt(i);
                int length = Character.charCount(cp);
                if (isCombiningMark(cp) && ++marks > MAX_COMBINING_MARKS) {
                    trimmed[0] = true;
                    for (int k = i; k < i + length; k++) {
                        drop[k] = true;
                    }
                }
                i += length;
            }
        }
        List<String> result = new ArrayList<>(runs.size());
        int offset = 0;
        for (Run run : runs) {
            StringBuilder kept = new StringBuilder(run.text().length());
            for (int i = 0; i < run.text().length(); i++) {
                if (!drop[offset + i]) {
                    kept.append(run.text().charAt(i));
                }
            }
            offset += run.text().length();
            result.add(kept.toString());
        }
        return result;
    }

    /** Combining marks (Mn, Mc, Me), not variation selectors (they pick a glyph, not ink). */
    public static boolean isCombiningMark(int cp) {
        int type = Character.getType(cp);
        return (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK) && !DocumentText.isVariationSelector(cp);
    }

    private static Run run(JsonValue value, String path, List<String> problems) {
        if (!(value instanceof JsonObject object)) {
            problems.add(path + ": must be an object {text, bold, italic, underline, size}");
            return null;
        }
        int before = problems.size();
        unknownKeys(object, RUN_KEYS, path, problems);
        String text = null;
        JsonValue textValue = object.get("text");
        if (!(textValue instanceof JsonString string)) {
            problems.add(path + ".text: must be a string");
        } else if (string.getString().length() > MAX_RAW_RUN_LENGTH) {
            problems.add(path + ".text: too long");
        } else {
            try {
                text = DocumentText.normalize(string.getString());
            } catch (DocumentText.InvalidTextException e) {
                problems.add(path + ".text: " + e.getMessage());
            }
        }
        boolean bold = bool(object, "bold", path, problems);
        boolean italic = bool(object, "italic", path, problems);
        boolean underline = bool(object, "underline", path, problems);
        TextSize size = TextSize.M;
        JsonValue sizeValue = object.get("size");
        if (sizeValue != null) {
            Optional<TextSize> parsed = sizeValue instanceof JsonString s ? TextSize.parse(s.getString())
                    : Optional.empty();
            if (parsed.isEmpty()) {
                problems.add(path + ".size: must be S, M, L or XL");
            } else {
                size = parsed.get();
            }
        }
        if (problems.size() != before || text == null || text.isEmpty()) {
            return null;
        }
        return new Run(text, bold, italic, underline, size);
    }

    private static boolean bool(JsonObject object, String key, String path, List<String> problems) {
        JsonValue value = object.get(key);
        if (value == null || value == JsonValue.FALSE) {
            return false;
        }
        if (value == JsonValue.TRUE) {
            return true;
        }
        problems.add(path + "." + key + ": must be true or false");
        return false;
    }

    private static void unknownKeys(JsonObject object, Set<String> allowed, String path, List<String> problems) {
        for (String key : object.keySet()) {
            if (!allowed.contains(key)) {
                problems.add(path + "." + safeKey(key) + ": unknown key");
            }
        }
    }

    /** A key as it may appear in an error message: printable ASCII, shortened. */
    private static String safeKey(String key) {
        StringBuilder safe = new StringBuilder();
        key.codePoints().limit(40).forEach(cp -> safe.append(cp >= 0x20 && cp < 0x7F ? (char) cp : '?'));
        return safe.toString();
    }
}
