package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A feed at the HTTP body limit of recurrence rules just inside every limit, expanded in a
 * child JVM with -Xmx128m: must need under 5 s of CPU time on the expanding thread (after a warm-up,
 * so class loading and JIT do not count, and independent of other load on the build machine), at most
 * 15 s wall clock, keep the single events and report the rest.
 */
class ExpansionStressTest {

    private static final long BODY_LIMIT = dev.inkboard.calendar.http.OutboundCalendarHttp.MAX_BODY_BYTES;

    private static String seq(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(Integer::toString).collect(Collectors.joining(","));
    }

    /** One VEVENT per rule shape, round robin, until 10 MiB. */
    static String feed() {
        List<String[]> shapes = List.of(
                // COUNT + BY: ical4j walks from DTSTART; 96 per day since 2020, just under the series limit
                new String[] {"20200101T000000Z", "FREQ=DAILY;COUNT=2000000;BYHOUR=" + seq(0, 23) + ";BYMINUTE=0,15,30,45"},
                // the same since 1999 is over the series limit and rejected up front
                new String[] {"19990101T000000Z", "FREQ=DAILY;COUNT=2000000;BYHOUR=" + seq(0, 23) + ";BYMINUTE=0,15,30,45"},
                // per-period set close to the bound
                new String[] {"20200101T000000Z", "FREQ=YEARLY;BYMONTH=" + seq(1, 12) + ";BYMONTHDAY=" + seq(1, 28)
                        + ";BYHOUR=" + seq(0, 23)},
                new String[] {"20261101T000000Z", "FREQ=SECONDLY"},
                new String[] {"20261101T000000Z", "FREQ=MINUTELY;BYHOUR=" + seq(0, 23)},
                new String[] {"19700101T000000Z", "FREQ=DAILY;BYMONTH=2;BYMONTHDAY=30"},
                new String[] {"19700101T000000Z", "FREQ=WEEKLY;COUNT=5000;BYDAY=MO,TU,WE,TH,FR,SA,SU"},
                new String[] {"20261201T080000Z", null});
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n");
        ics.append("BEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:20261203T100000Z\r\nEND:VEVENT\r\n");
        for (int i = 0; ics.length() < BODY_LIMIT - 1000; i++) {
            String[] shape = shapes.get(i % shapes.size());
            ics.append("BEGIN:VEVENT\r\nUID:s").append(i).append("\r\nSUMMARY:Series ").append(i)
                    .append("\r\nDTSTART:").append(shape[0]).append("\r\n");
            if (shape[1] != null) {
                ics.append("RRULE:").append(shape[1]).append("\r\n");
            }
            ics.append("END:VEVENT\r\n");
        }
        return ics.append("END:VCALENDAR\r\n").toString();
    }

    /** Child JVM: args = feed file; {@code --write <file>} writes the feed instead (manual measurements). */
    public static void main(String[] args) throws Exception {
        if (args[0].equals("--write")) {
            Files.writeString(Path.of(args[1]), feed(), StandardCharsets.UTF_8);
            return;
        }
        String ics = Files.readString(Path.of(args[0]));
        // warm-up: the same code paths on a small slice (class loading, JIT), then measure the real feed
        CalendarExpander.expand("warm", warmUpSlice(ics),
                ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, ZoneId.of("Europe/Berlin")), Instant.EPOCH);
        System.gc();
        long before = heapUsed();
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            pool.resetPeakUsage();
        }
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long cpu0 = threads.getCurrentThreadCpuTime();
        long t0 = System.nanoTime();
        try {
            CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics,
                    ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, ZoneId.of("Europe/Berlin")), Instant.EPOCH);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            long cpuMs = (threads.getCurrentThreadCpuTime() - cpu0) / 1_000_000;
            boolean good = snapshot.events().stream().anyMatch(e -> e.uid().equals("good"));
            boolean partly = snapshot.problems().stream().anyMatch(p -> p.message().startsWith("Feed too large"));
            System.out.println("RESULT ok good=" + good + " partly=" + partly + " events=" + snapshot.events().size()
                    + " problems=" + snapshot.problems().size() + " ms=" + ms + " cpuMs=" + cpuMs + " extraHeapMb="
                    + (peakHeap() - before) / (1024 * 1024));
        } catch (Throwable t) {
            System.out.println("RESULT thrown " + t);
        }
    }

    /** The calendar head plus the first ~40 events, closed: a small feed with every rule shape. */
    static String warmUpSlice(String ics) {
        int end = 0;
        for (int i = 0; i < 40; i++) {
            int next = ics.indexOf("END:VEVENT\r\n", end);
            if (next < 0) {
                break;
            }
            end = next + "END:VEVENT\r\n".length();
        }
        if (end == 0) {
            return ics;
        }
        return ics.substring(0, end) + "END:VCALENDAR\r\n";
    }

    private static long heapUsed() {
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    private static long peakHeap() {
        long sum = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                sum += pool.getPeakUsage().getUsed();
            }
        }
        return sum;
    }

    /** A body at the limit of the shortest possible content lines, inside one VEVENT. */
    static String shortLineFeed() {
        StringBuilder ics = new StringBuilder((int) BODY_LIMIT)
                .append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:x\r\nDTSTART:20261202T100000Z\r\n");
        while (ics.length() < BODY_LIMIT - 200) {
            ics.append("X-A:1\r\n");
        }
        return ics.append("END:VEVENT\r\nBEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:20261203T100000Z\r\n")
                .append("END:VEVENT\r\nEND:VCALENDAR\r\n").toString();
    }

    private static String runChild(Path file, String heap) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process process = new ProcessBuilder(List.of(java.toString(), "-Xmx" + heap, "-XX:+UseSerialGC",
                "-cp", System.getProperty("java.class.path"), ExpansionStressTest.class.getName(), file.toString()))
                .redirectErrorStream(true)
                .start();
        boolean finished = process.waitFor(60, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            return "RESULT timeout";
        }
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        String result = out.lines().filter(l -> l.startsWith("RESULT")).findFirst().orElse("RESULT none: " + out);
        System.out.println("[stress] " + file.getFileName() + " at " + heap + ": " + result);
        return result;
    }

    private static long millis(String result) {
        return Long.parseLong(result.replaceAll(".* ms=(\\d+).*", "$1"));
    }

    private static long cpuMillis(String result) {
        return Long.parseLong(result.replaceAll(".* cpuMs=(\\d+).*", "$1"));
    }

    @Test
    void bodyLimitOfNearBoundRulesFinishesQuicklyInA128MegabyteHeap(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("stress.ics"), feed(), StandardCharsets.UTF_8);
        assertThat(Files.size(file)).isGreaterThan(BODY_LIMIT - 2000);

        String result = runChild(file, "128m");

        assertThat(result).startsWith("RESULT ok good=true partly=true");
        assertThat(cpuMillis(result)).as(result).isLessThan(5_000);
        assertThat(millis(result)).as(result).isLessThan(15_000);
    }

    @Test
    void bodyLimitOfShortLinesFitsA128MegabyteHeap(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("short-lines.ics"), shortLineFeed(), StandardCharsets.UTF_8);
        assertThat(Files.size(file)).isGreaterThan(BODY_LIMIT - 300).isLessThanOrEqualTo(BODY_LIMIT);

        String result = runChild(file, "128m");

        assertThat(result).startsWith("RESULT ok good=true");
        assertThat(cpuMillis(result)).as(result).isLessThan(5_000);
        assertThat(millis(result)).as(result).isLessThan(15_000);
    }
}
