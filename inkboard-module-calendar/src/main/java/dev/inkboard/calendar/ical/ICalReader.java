package dev.inkboard.calendar.ical;

import dev.inkboard.calendar.model.FeedProblem;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.fortuna.ical4j.data.CalendarParserImpl;
import net.fortuna.ical4j.data.ContentHandler;
import net.fortuna.ical4j.data.ParserException;
import net.fortuna.ical4j.data.UnfoldingReader;

/**
 * Reads iCalendar text into {@link RawComponent}s with the ical4j lexer (line unfolding, parameter
 * quoting), without interpreting any value.
 *
 * <p>Robustness: if the document as a whole is structurally broken (missing {@code END}, garbage
 * lines ical4j cannot lex), it is split into its top-level components and each one is read on its
 * own; broken components are skipped and reported as {@link FeedProblem}s, the rest is kept.
 */
public final class ICalReader {

    /** Components that can appear directly inside VCALENDAR. */
    private static final Set<String> TOP_LEVEL = Set.of(
            "VEVENT", "VTODO", "VJOURNAL", "VFREEBUSY", "VTIMEZONE", "VAVAILABILITY");

    /**
     * Maximum nesting of components, VCALENDAR included. Real data needs 3 to 4 (VCALENDAR, VTIMEZONE,
     * STANDARD or VCALENDAR, VEVENT, VALARM). ical4j's parser recurses once per level and overflows
     * the stack after a few thousand, so deeper components are skipped before ical4j sees them.
     */
    static final int MAX_DEPTH = 10;

    /**
     * Content lines kept per document. A 4 MiB body of real events has about 100,000; the cap
     * bounds the line list and everything built from it (about 37 bytes of heap per byte of a
     * short-line feed were measured before the caps).
     */
    static final int MAX_LINES = 200_000;

    /** Properties kept per component (real events have a few dozen, Outlook descriptions included). */
    static final int MAX_PROPERTIES = 1_000;

    private ICalReader() {
    }

    /** Components of all VCALENDARs in the text plus what had to be skipped. */
    public record Result(List<RawComponent> components, List<FeedProblem> problems) {

        public Result {
            components = List.copyOf(components);
            problems = List.copyOf(problems);
        }
    }

    /**
     * @param source used in problem reports (href or URL)
     * @throws ICalParseException if the text contains no VCALENDAR at all
     */
    public static Result read(String text, String source) throws ICalParseException {
        ProblemList problems = new ProblemList();
        Result result = read(text, source, problems);
        return new Result(result.components(), problems.toList());
    }

    /**
     * Same, but problems are added to {@code problems} (a bounded {@link ProblemList} shared by all
     * documents of a payload); the returned result's own problem list is empty.
     */
    static Result read(String text, String source, List<FeedProblem> problems) throws ICalParseException {
        String raw = text == null ? "" : text;
        int start = !raw.isEmpty() && raw.charAt(0) == '﻿' ? 1 : 0;
        if (indexOfIgnoreCase(raw, "BEGIN:VCALENDAR", start) < 0) {
            throw new ICalParseException("Not an iCalendar document (no BEGIN:VCALENDAR), starts with: '"
                    + preview(raw.substring(start, Math.min(raw.length(), start + 200))) + "'");
        }
        // one pass over the text: unfolded, BEGIN/END names in upper case (RFC 5545 3.1: names are
        // case-insensitive), properties over the per-component cap dropped, at most MAX_LINES kept.
        // No other full copy of the text is made.
        List<String> lines = scan(raw, start, MAX_LINES, MAX_PROPERTIES, true, source, problems);
        int depth = maxDepth(lines);
        if (depth > MAX_DEPTH) {
            // ical4j's parser recurses once per level: never hand it a deeply nested document
            problems.add(new FeedProblem(source, "", "Malformed iCalendar document (components nested " + depth
                    + " levels deep, at most " + MAX_DEPTH + " allowed); reading it component by component"));
        } else {
            try {
                List<RawComponent> parsed = parse(String.join("\r\n", lines) + "\r\n");
                long announced = lines.stream().filter(ICalReader::beginsTopLevelComponent).count();
                long read = parsed.stream().filter(c -> TOP_LEVEL.contains(c.name())).count();
                if (announced == read) {
                    return new Result(parsed, List.of());
                }
                // ical4j is lenient and can silently swallow components next to garbage lines
                problems.add(new FeedProblem(source, "", "Malformed iCalendar document (" + announced
                        + " components announced, " + read + " readable); reading it component by component"));
            } catch (ParserException | IOException | RuntimeException e) {
                problems.add(new FeedProblem(source, "", "Malformed iCalendar document (" + e.getMessage()
                        + "); reading it component by component"));
            }
        }
        List<RawComponent> components = new ArrayList<>();
        for (Block block : split(lines)) {
            if (block.error != null) {
                problems.add(new FeedProblem(source, block.uid(), "Skipped broken " + block.name + " at line "
                        + block.startLine + ": " + block.error));
                continue;
            }
            String wrapped = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + String.join("\r\n", block.lines)
                    + "\r\nEND:VCALENDAR\r\n";
            try {
                List<RawComponent> parsed = parse(wrapped);
                if (parsed.stream().noneMatch(c -> c.name().equals(block.name))) {
                    problems.add(new FeedProblem(source, block.uid(), "Skipped unreadable " + block.name
                            + " at line " + block.startLine));
                }
                components.addAll(parsed);
            } catch (ParserException | IOException | RuntimeException e) {
                problems.add(new FeedProblem(source, block.uid(), "Skipped broken " + block.name + " at line "
                        + block.startLine + ": " + e.getMessage()));
            }
        }
        return new Result(components, List.of());
    }

    /** Upper-cases BEGIN/END lines (their names); all other lines are kept as they are. */
    static List<String> normalize(List<String> lines) {
        List<String> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            String trimmed = line.strip();
            if (trimmed.regionMatches(true, 0, "BEGIN:", 0, 6) || trimmed.regionMatches(true, 0, "END:", 0, 4)) {
                result.add(trimmed.toUpperCase(Locale.ROOT));
            } else {
                result.add(line);
            }
        }
        return result;
    }

    /** Deepest nesting of BEGIN lines (VCALENDAR is level 1); expects {@link #normalize}d lines. */
    static int maxDepth(List<String> lines) {
        int depth = 0;
        int max = 0;
        for (String line : lines) {
            if (line.startsWith("BEGIN:")) {
                max = Math.max(max, ++depth);
            } else if (line.startsWith("END:") && depth > 0) {
                depth--;
            }
        }
        return max;
    }

    private static List<RawComponent> parse(String ics) throws ParserException, IOException {
        Collector collector = new Collector();
        new CalendarParserImpl().parse(new UnfoldingReader(new StringReader(ics), true), collector);
        if (!collector.stack.isEmpty()) {
            throw new IOException("Unexpected end of document");
        }
        return collector.result;
    }

    private static String preview(String text) {
        String flat = text.strip().replaceAll("\\s+", " ");
        String cut = flat.length() > 40 ? flat.substring(0, 40) + "..." : flat;
        return cut.replaceAll("[^\\p{Print}]", "?");
    }

    /** Builds RawComponents from ical4j's parser callbacks. */
    private static final class Collector implements ContentHandler {

        private static final class Builder {
            final String name;
            final List<RawProperty> properties = new ArrayList<>();
            final List<RawComponent> children = new ArrayList<>();

            Builder(String name) {
                this.name = name;
            }
        }

        final List<RawComponent> result = new ArrayList<>();
        final Deque<Builder> stack = new ArrayDeque<>();
        private String propertyName;
        private Map<String, String> params;
        private String propertyValue;

        @Override
        public void startCalendar() {
            stack.push(new Builder("VCALENDAR"));
        }

        @Override
        public void endCalendar() {
            Builder calendar = stack.pop();
            result.addAll(calendar.children);
        }

        @Override
        public void startComponent(String name) {
            stack.push(new Builder(name));
        }

        @Override
        public void endComponent(String name) {
            Builder done = stack.pop();
            RawComponent component = new RawComponent(done.name, done.properties, done.children);
            if (stack.isEmpty()) {
                result.add(component);
            } else {
                stack.peek().children.add(component);
            }
        }

        @Override
        public void startProperty(String name) {
            propertyName = name;
            params = new LinkedHashMap<>();
            propertyValue = "";
        }

        @Override
        public void propertyValue(String value) {
            propertyValue = value;
        }

        @Override
        public void parameter(String name, String value) {
            String key = name.toUpperCase(Locale.ROOT);
            String unquoted = unquote(value);
            params.merge(key, unquoted, (a, b) -> a + "," + b);
        }

        @Override
        public void endProperty(String name) {
            if (!stack.isEmpty() && propertyName != null) {
                stack.peek().properties.add(new RawProperty(propertyName, params, propertyValue));
            }
            propertyName = null;
        }

        private static String unquote(String value) {
            if (value != null && value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                return value.substring(1, value.length() - 1);
            }
            return value == null ? "" : value;
        }
    }

    /** A top-level component's lines, found by the line-based fallback splitter. */
    private static final class Block {
        final String name;
        final int startLine;
        final List<String> lines = new ArrayList<>();
        String error;
        boolean tooDeep;

        Block(String name, int startLine) {
            this.name = name;
            this.startLine = startLine;
        }

        String uid() {
            for (String line : lines) {
                if (line.regionMatches(true, 0, "UID", 0, 3) && line.length() > 3
                        && (line.charAt(3) == ':' || line.charAt(3) == ';')) {
                    int colon = line.indexOf(':');
                    return colon < 0 ? "" : line.substring(colon + 1).trim();
                }
            }
            return "";
        }
    }

    /**
     * Splits unfolded lines into top-level component blocks. Blocks with an unbalanced structure
     * get an error and are reported instead of parsed.
     */
    private static List<Block> split(List<String> lines) {
        List<Block> blocks = new ArrayList<>();
        Block current = null;
        Deque<String> open = new ArrayDeque<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String upper = line.trim().toUpperCase(Locale.ROOT);
            if (upper.startsWith("BEGIN:")) {
                String name = upper.substring(6).trim();
                if (name.equals("VCALENDAR") || (current != null && TOP_LEVEL.contains(name))) {
                    if (current != null) {
                        current.error = "missing END:" + open.peekLast();
                        blocks.add(current);
                        current = null;
                        open.clear();
                    }
                    if (name.equals("VCALENDAR")) {
                        continue;
                    }
                }
                if (current == null) {
                    current = new Block(name, i + 1);
                }
                open.push(name);
                current.lines.add(line);
                if (open.size() > MAX_DEPTH - 1) {
                    // VCALENDAR is the first level; the block is read to its end but never parsed
                    current.tooDeep = true;
                }
            } else if (upper.startsWith("END:")) {
                if (current == null) {
                    continue;
                }
                String name = upper.substring(4).trim();
                current.lines.add(line);
                if (name.equals(open.peek())) {
                    open.pop();
                    if (open.isEmpty()) {
                        if (current.tooDeep) {
                            current.error = "components nested deeper than " + MAX_DEPTH + " levels";
                        }
                        blocks.add(current);
                        current = null;
                    }
                } else {
                    current.error = "END:" + name + " where END:" + open.peek() + " was expected";
                    blocks.add(current);
                    current = null;
                    open.clear();
                }
            } else if (current != null) {
                current.lines.add(line);
            }
        }
        if (current != null) {
            current.error = "missing END:" + open.peekLast() + " before the end of the document";
            blocks.add(current);
        }
        return blocks;
    }

    private static boolean beginsTopLevelComponent(String line) {
        String upper = line.trim().toUpperCase(Locale.ROOT);
        return upper.startsWith("BEGIN:") && TOP_LEVEL.contains(upper.substring(6).trim());
    }

    /** RFC 5545 unfolding; accepts CRLF, LF and CR line ends. No limits, no normalization. */
    static List<String> unfold(String ics) {
        return scan(ics, 0, Integer.MAX_VALUE, Integer.MAX_VALUE, false, "", new ArrayList<>());
    }

    /**
     * Unfolds {@code text} from {@code start} in one pass without splitting it into an array first.
     * Properties beyond {@code maxProperties} in one component are dropped (one problem per
     * component), and scanning stops after {@code maxLines} kept lines (one problem).
     */
    static List<String> scan(String text, int start, int maxLines, int maxProperties, boolean normalize,
            String source, List<FeedProblem> problems) {
        LineSink sink = new LineSink(maxLines, maxProperties, normalize, source, problems);
        StringBuilder pending = new StringBuilder();
        boolean hasPending = false;
        int pos = start;
        int n = text.length();
        while (pos < n && !sink.stopped) {
            int end = pos;
            while (end < n && text.charAt(end) != '\r' && text.charAt(end) != '\n') {
                end++;
            }
            boolean continuation = end > pos && (text.charAt(pos) == ' ' || text.charAt(pos) == '\t');
            if (continuation && hasPending) {
                pending.append(text, pos + 1, end);
            } else {
                if (hasPending) {
                    sink.accept(pending.toString());
                }
                pending.setLength(0);
                hasPending = end > pos;
                if (hasPending) {
                    pending.append(text, pos, end);
                }
            }
            if (end < n && text.charAt(end) == '\r' && end + 1 < n && text.charAt(end + 1) == '\n') {
                end++;
            }
            pos = end + 1;
        }
        if (hasPending && !sink.stopped) {
            sink.accept(pending.toString());
        }
        sink.finish();
        return sink.lines;
    }

    /** Receives unfolded lines and applies the structural limits. */
    private static final class LineSink {
        final List<String> lines = new ArrayList<>();
        private final int maxLines;
        private final int maxProperties;
        private final boolean normalize;
        private final String source;
        private final List<FeedProblem> problems;
        /** Open components: name, properties seen, properties dropped. Index 0: outside any component. */
        private final Deque<Object[]> open = new ArrayDeque<>();
        boolean stopped;

        LineSink(int maxLines, int maxProperties, boolean normalize, String source, List<FeedProblem> problems) {
            this.maxLines = maxLines;
            this.maxProperties = maxProperties;
            this.normalize = normalize;
            this.source = source;
            this.problems = problems;
            open.push(new Object[] {"(document)", 0, 0});
        }

        void accept(String line) {
            String trimmed = line.strip();
            boolean begin = trimmed.regionMatches(true, 0, "BEGIN:", 0, 6);
            boolean end = trimmed.regionMatches(true, 0, "END:", 0, 4);
            if (begin) {
                String name = trimmed.substring(6).strip().toUpperCase(Locale.ROOT);
                open.push(new Object[] {name, 0, 0});
            } else if (end) {
                if (open.size() > 1) {
                    reportDropped(open.pop());
                }
            } else {
                Object[] current = open.peek();
                int seen = (int) current[1] + 1;
                current[1] = seen;
                if (seen > maxProperties) {
                    current[2] = (int) current[2] + 1;
                    return;
                }
            }
            if (lines.size() >= maxLines) {
                stopped = true;
                problems.add(new FeedProblem(source, "", "Document has more than " + maxLines
                        + " content lines; the rest is ignored"));
                return;
            }
            lines.add(normalize && (begin || end) ? trimmed.toUpperCase(Locale.ROOT) : line);
        }

        void finish() {
            while (!open.isEmpty()) {
                reportDropped(open.pop());
            }
        }

        private void reportDropped(Object[] component) {
            int dropped = (int) component[2];
            if (dropped > 0) {
                problems.add(new FeedProblem(source, "", "Ignored " + dropped + " properties of "
                        + ICalValues.shorten((String) component[0]) + " beyond " + maxProperties));
            }
        }
    }

    /** Case-insensitive search without an upper-cased copy of the whole text. */
    static int indexOfIgnoreCase(String text, String needle, int from) {
        int last = text.length() - needle.length();
        for (int i = from; i <= last; i++) {
            if (text.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }
}
