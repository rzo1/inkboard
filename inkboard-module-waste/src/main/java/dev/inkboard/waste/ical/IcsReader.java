package dev.inkboard.waste.ical;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fortuna.ical4j.data.CalendarParserImpl;
import net.fortuna.ical4j.data.ContentHandler;
import net.fortuna.ical4j.data.ParserException;

/**
 * Reads the VEVENTs of an iCalendar text with the ical4j lexer (parameter quoting, property syntax), without
 * interpreting any value.
 *
 * <p>Structure first, bounded: one pass over the text unfolds the lines and tracks BEGIN/END on an explicit stack
 * (no recursion), keeping only the own property lines of every VEVENT that sits directly in a VCALENDAR (nested
 * VALARMs and everything else are dropped). Each such event is then handed to ical4j on its own, wrapped in a
 * minimal VCALENDAR, so ical4j never sees a nesting depth above two (its parser recurses per level) and a broken
 * event costs only itself. Limits: {@value #MAX_LINES} lines, {@value #MAX_EVENTS} events,
 * {@value #MAX_PROPERTIES} properties per event; what is cut off becomes a problem.
 */
public final class IcsReader {

    static final int MAX_LINES = 100_000;
    static final int MAX_EVENTS = 5_000;
    static final int MAX_PROPERTIES = 200;
    /** Longest content line kept (an event's description can be long; the properties we use are short). */
    static final int MAX_LINE_LENGTH = 16 * 1024;
    /** Deepest nesting tracked (real data: VCALENDAR, VTIMEZONE, STANDARD or VCALENDAR, VEVENT, VALARM). */
    static final int MAX_DEPTH = 16;

    /** Events plus what had to be skipped. */
    public record Result(List<RawEvent> events, List<String> problems) {

        public Result {
            events = List.copyOf(events);
            problems = List.copyOf(problems);
        }
    }

    private IcsReader() {
    }

    /** @throws IcsParseException if the text contains no VCALENDAR at all */
    public static Result read(String text) throws IcsParseException {
        String raw = text == null ? "" : text;
        if (!IcsText.looksLikeICalendar(raw)) {
            throw new IcsParseException("Not an iCalendar document (no BEGIN:VCALENDAR)");
        }
        Problems problems = new Problems();
        List<Block> blocks = blocks(raw, problems);
        List<RawEvent> events = new ArrayList<>();
        for (Block block : blocks) {
            try {
                events.add(new RawEvent(parse(block.lines), block.startLine));
            } catch (ParserException | IOException | RuntimeException e) {
                problems.add("Skipped a broken event at line " + block.startLine + " ("
                        + e.getClass().getSimpleName() + ")");
            }
        }
        return new Result(events, problems.list);
    }

    /** One pass: unfolded lines, BEGIN/END stack, the own lines of top-level VEVENTs. */
    private static List<Block> blocks(String text, Problems problems) {
        Scanner scanner = new Scanner(problems);
        int lineCount = 0;
        int pos = 0;
        int n = text.length();
        StringBuilder line = new StringBuilder();
        int lineNumber = 0;
        int pendingLine = 0;
        while (pos <= n) {
            int end = pos;
            while (end < n && text.charAt(end) != '\r' && text.charAt(end) != '\n') {
                end++;
            }
            lineNumber++;
            boolean continuation = end > pos && (text.charAt(pos) == ' ' || text.charAt(pos) == '\t');
            if (continuation && !line.isEmpty()) {
                appendBounded(line, text, pos + 1, end);
            } else {
                if (!line.isEmpty()) {
                    if (++lineCount > MAX_LINES) {
                        problems.add("The document has more than " + MAX_LINES + " lines; the rest is ignored");
                        line.setLength(0);
                        break;
                    }
                    scanner.accept(line.toString(), pendingLine);
                }
                line.setLength(0);
                appendBounded(line, text, pos, end);
                pendingLine = lineNumber;
            }
            if (end >= n) {
                break;
            }
            pos = end + (text.charAt(end) == '\r' && end + 1 < n && text.charAt(end + 1) == '\n' ? 2 : 1);
        }
        if (!line.isEmpty()) {
            scanner.accept(line.toString(), pendingLine);
        }
        if (scanner.current != null) {
            problems.add("An event at line " + scanner.current.startLine + " has no END:VEVENT; it is ignored");
        }
        return scanner.blocks;
    }

    private static void appendBounded(StringBuilder line, String text, int from, int to) {
        int room = MAX_LINE_LENGTH - line.length();
        if (room > 0) {
            line.append(text, from, Math.min(to, from + room));
        }
    }

    /**
     * The BEGIN/END state machine. The stack holds at most {@value #MAX_DEPTH} names; deeper components are only
     * counted ({@code overflow}), so a document of nothing but BEGIN lines costs linear time and constant memory.
     */
    private static final class Scanner {
        final Deque<String> open = new ArrayDeque<>();
        final List<Block> blocks = new ArrayList<>();
        final Problems problems;
        Block current;
        int overflow;
        boolean eventsCapped;
        boolean depthReported;

        Scanner(Problems problems) {
            this.problems = problems;
        }

        void accept(String line, int lineNumber) {
            String trimmed = line.strip();
            if (trimmed.regionMatches(true, 0, "BEGIN:", 0, 6)) {
                if (open.size() >= MAX_DEPTH) {
                    overflow++;
                    if (!depthReported) {
                        depthReported = true;
                        problems.add("Components nested deeper than " + MAX_DEPTH + " levels are ignored (line "
                                + lineNumber + ")");
                    }
                    return;
                }
                String name = trimmed.substring(6).strip().toUpperCase(Locale.ROOT);
                open.push(name);
                if (name.equals("VEVENT") && open.size() == 2 && "VCALENDAR".equals(open.peekLast())) {
                    if (blocks.size() >= MAX_EVENTS) {
                        if (!eventsCapped) {
                            eventsCapped = true;
                            problems.add("More than " + MAX_EVENTS + " events; the rest is ignored");
                        }
                        return;
                    }
                    current = new Block(lineNumber);
                }
                return;
            }
            if (trimmed.regionMatches(true, 0, "END:", 0, 4)) {
                if (overflow > 0) {
                    overflow--;
                    return;
                }
                String name = trimmed.substring(4).strip().toUpperCase(Locale.ROOT);
                if (!open.contains(name)) {
                    return; // stray END: ignored
                }
                // close everything up to the matching BEGIN (tolerates a missing END of a nested component)
                while (!open.isEmpty() && !open.pop().equals(name)) {
                    // popped
                }
                if (current != null && name.equals("VEVENT") && open.size() == 1) {
                    blocks.add(current);
                    current = null;
                } else if (current != null && open.size() < 2) {
                    problems.add("An event at line " + current.startLine + " has no END:VEVENT; it is ignored");
                    current = null;
                }
                return;
            }
            if (current != null && open.size() == 2) {
                if (current.lines.size() < MAX_PROPERTIES) {
                    current.lines.add(line);
                } else if (!current.capped) {
                    current.capped = true;
                    problems.add("An event at line " + current.startLine + " has more than " + MAX_PROPERTIES
                            + " properties; the rest is ignored");
                }
            }
        }
    }

    private static List<RawProperty> parse(List<String> lines) throws ParserException, IOException {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\n");
        for (String line : lines) {
            ics.append(line).append("\r\n");
        }
        ics.append("END:VEVENT\r\nEND:VCALENDAR\r\n");
        Collector collector = new Collector();
        new CalendarParserImpl().parse(new StringReader(ics.toString()), collector);
        return collector.properties;
    }

    /** The own lines of one top-level VEVENT. */
    private static final class Block {
        final int startLine;
        final List<String> lines = new ArrayList<>();
        boolean capped;

        Block(int startLine) {
            this.startLine = startLine;
        }
    }

    /** Collects the properties of the single VEVENT from ical4j's parser callbacks. */
    private static final class Collector implements ContentHandler {

        final List<RawProperty> properties = new ArrayList<>();
        private int depth;
        private String name;
        private Map<String, String> params;
        private String value;

        @Override
        public void startCalendar() {
            depth = 1;
        }

        @Override
        public void endCalendar() {
            depth = 0;
        }

        @Override
        public void startComponent(String component) {
            depth++;
        }

        @Override
        public void endComponent(String component) {
            depth--;
        }

        @Override
        public void startProperty(String property) {
            name = property;
            params = new LinkedHashMap<>();
            value = "";
        }

        @Override
        public void propertyValue(String propertyValue) {
            value = propertyValue;
        }

        @Override
        public void parameter(String key, String parameterValue) {
            String unquoted = parameterValue == null ? "" : parameterValue;
            if (unquoted.length() >= 2 && unquoted.startsWith("\"") && unquoted.endsWith("\"")) {
                unquoted = unquoted.substring(1, unquoted.length() - 1);
            }
            params.merge(key.toUpperCase(Locale.ROOT), unquoted, (a, b) -> a + "," + b);
        }

        @Override
        public void endProperty(String property) {
            if (depth == 2 && name != null) {
                properties.add(new RawProperty(name, params, value));
            }
            name = null;
        }
    }

    /** At most 20 problem texts, plus a count of the rest. */
    static final class Problems {
        static final int MAX = 20;
        final List<String> list = new ArrayList<>();
        private int dropped;

        void add(String problem) {
            if (list.size() < MAX) {
                list.add(problem);
            } else {
                dropped++;
                if (dropped == 1) {
                    list.add("... further problems not listed");
                }
            }
        }
    }
}
