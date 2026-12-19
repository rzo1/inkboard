package dev.inkboard.calendar.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModelTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void toStringNeverShowsFeedUrlsOrBodiesButTheDataKeepsThem() {
        String url = "https://p01-caldav.icloud.com/published/2/s3cr3t?token=t0k3n";
        FeedProblem problem = new FeedProblem(url, "u", "broken");
        PayloadDocument document = new PayloadDocument(url, "\"e\"", "BEGIN:VCALENDAR SUMMARY:Arzt");
        CalendarPayload payload = new CalendarPayload("c", List.of(document), "", Instant.EPOCH);
        CalendarSnapshot snapshot = new CalendarSnapshot("c", "", Instant.EPOCH,
                ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, BERLIN), List.of(), List.of(problem));

        for (Object o : List.of(problem, document, payload, snapshot)) {
            assertThat(o.toString()).doesNotContain("s3cr3t").doesNotContain("t0k3n").doesNotContain("Arzt");
        }
        assertThat(problem.toString()).contains("https://p01-caldav.icloud.com/…");
        assertThat(document.toString()).contains("28 chars");
        assertThat(problem.source()).isEqualTo(url);
        assertThat(document.source()).isEqualTo(url);
    }

    @Test
    void timedEventEndingAtMidnightDoesNotShowOnTheNextDay() {
        CalendarEvent event = new CalendarEvent("c", "u", "Party", "", ZonedDateTime.of(2026, 12, 31, 20, 0, 0, 0, BERLIN),
                ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, BERLIN), false, null);

        assertThat(event.lastDay(BERLIN)).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(event.occursOn(LocalDate.of(2027, 1, 1), BERLIN)).isFalse();
        assertThat(event.recurrence()).isEqualTo(RecurrenceInfo.SINGLE);
        assertThat(event.occurrenceKey()).isEqualTo("u");
    }

    @Test
    void nullTextsBecomeEmptyAndEndBeforeStartIsRejected() {
        ZonedDateTime start = ZonedDateTime.of(2026, 12, 1, 10, 0, 0, 0, BERLIN);
        CalendarEvent event = new CalendarEvent("c", "u", null, null, start, start, false, null);

        assertThat(event.title()).isEmpty();
        assertThat(event.location()).isEmpty();
        assertThatThrownBy(() -> new CalendarEvent("c", "u", "", "", start, start.minusMinutes(1), false, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void windowIsDayBasedInItsZone() {
        ExpansionWindow window = ExpansionWindow.days(LocalDate.of(2026, 10, 25), 1, BERLIN);

        assertThat(window.from()).isEqualTo(Instant.parse("2026-10-24T22:00:00Z"));
        assertThat(window.to()).isEqualTo(Instant.parse("2026-10-25T23:00:00Z"));
        assertThatThrownBy(() -> new ExpansionWindow(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 2), BERLIN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void snapshotIsMadeOfPlainSerializableValues() throws Exception {
        CalendarEvent event = new CalendarEvent("c", "u", "Größe", "Müßiggang", ZonedDateTime.of(2026, 12, 1, 10, 0, 0, 0,
                BERLIN), ZonedDateTime.of(2026, 12, 1, 11, 0, 0, 0, BERLIN), false,
                new RecurrenceInfo(RecurrenceInfo.Kind.OCCURRENCE, "2026-12-01T09:00:00Z"));
        CalendarSnapshot snapshot = new CalendarSnapshot("c", "\"e\"", Instant.parse("2026-12-01T08:00:00Z"),
                ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, BERLIN), List.of(event),
                List.of(new FeedProblem("x.ics", "u", "m")));

        // records of java.time values: no custom (de)serialization code needed by the integration
        assertThat(roundTrip(new SerializableBox(snapshot.events().getFirst().start(),
                snapshot.window().firstDay(), snapshot.fetchedAt()))).isEqualTo(new SerializableBox(event.start(),
                LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T08:00:00Z")));
        assertThat(snapshot.events()).isUnmodifiable();
        assertThat(snapshot.problems()).isUnmodifiable();
    }

    private record SerializableBox(ZonedDateTime start, LocalDate day, Instant at) implements Serializable {
    }

    private static Object roundTrip(Object value) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return in.readObject();
        }
    }

    @Test
    void payloadDefaults() {
        CalendarPayload payload = new CalendarPayload("c", null, null, Instant.EPOCH);

        assertThat(payload.documents()).isEmpty();
        assertThat(payload.etag()).isEmpty();
        assertThat(new PayloadDocument(null, null, "x")).isEqualTo(new PayloadDocument("", "", "x"));
    }
}
