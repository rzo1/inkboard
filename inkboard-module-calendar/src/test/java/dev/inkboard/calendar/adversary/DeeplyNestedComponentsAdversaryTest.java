package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * [MAJOR] A feed with deeply nested BEGIN/END blocks makes ical4j's recursive-descent parser throw
 * {@link StackOverflowError}. It is an {@link Error}, so {@code ICalReader.read} (catches
 * {@code ParserException | IOException | RuntimeException}) and {@code CalendarExpander.expand}
 * ("never throws for content problems") let it escape. 10 000 levels are about 160 KB, far below
 * the 10 MiB body limit. In the M2 integration this kills the refresh run (and a periodic task of a
 * {@code ScheduledExecutorService} is silently cancelled after an uncaught throwable).
 *
 * <p>Expected: the broken component is skipped with a {@code FeedProblem}, the good event is kept.
 */
class DeeplyNestedComponentsAdversaryTest {

    private static final ExpansionWindow WINDOW =
            ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, ZoneId.of("Europe/Berlin"));

    private static String nestedFeed(int depth) {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Adversary//EN\r\n")
                .append("BEGIN:VEVENT\r\nUID:nested\r\nSUMMARY:Nested\r\nDTSTART:20261202T100000Z\r\n");
        ics.append("BEGIN:X-NEST\r\n".repeat(depth));
        ics.append("END:X-NEST\r\n".repeat(depth));
        ics.append("END:VEVENT\r\n")
                .append("BEGIN:VEVENT\r\nUID:good\r\nSUMMARY:Good\r\nDTSTART:20261203T100000Z\r\nEND:VEVENT\r\n")
                .append("END:VCALENDAR\r\n");
        return ics.toString();
    }

    @Test
    void deeplyNestedComponentsDoNotEscapeAsStackOverflowError() throws Exception {
        String ics = nestedFeed(50_000); // about 0.8 MB
        AtomicReference<Object> outcome = new AtomicReference<>();
        // own thread with a typical 1 MiB stack, so the result does not depend on the runner thread
        Thread worker = new Thread(null, () -> {
            Throwable thrown = catchThrowable(() -> outcome.set(
                    CalendarExpander.expand("cal", ics, WINDOW, Instant.parse("2026-12-01T00:00:00Z"))));
            if (thrown != null) {
                outcome.set(thrown);
            }
        }, "expander", 1024 * 1024);
        worker.start();
        worker.join(60_000);

        assertThat(outcome.get())
                .as("CalendarExpander.expand must not throw for a malformed feed")
                .isInstanceOf(CalendarSnapshot.class);
        CalendarSnapshot snapshot = (CalendarSnapshot) outcome.get();
        assertThat(snapshot.events()).extracting(CalendarEvent::uid).contains("good");
        assertThat(snapshot.problems()).isNotEmpty();
    }
}
