package dev.inkboard.todo.demo;

import dev.inkboard.todo.domain.DueDate;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.Priority;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoOrdering;
import dev.inkboard.todo.widget.TodoWidgetModel;
import dev.inkboard.todo.widget.TodoWidgetSource;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Fixed, realistic demo data for the screenshot gallery and for tests: two persons plus the shared
 * household list. Deterministic: no randomness, no system clock.
 *
 * <p>Clock: Wednesday 2026-12-09 17:30 Europe/Berlin (the same moment as the meal plan demo data).
 * Covers: overdue all-day and timed items, due today (all-day and later today), tomorrow, within the
 * week, later than a week, no due date, high priority, recently done (within 24 h), done long ago, a
 * very long title, umlauts.
 *
 * <p>Persons are a core concept from M2 on; until then the gallery uses {@link #PERSONS} for names,
 * initials and marker order.
 */
public final class TodoDemoData {

    public static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
    public static final Instant NOW = ZonedDateTime.of(2026, 12, 9, 17, 30, 0, 0, ZONE).toInstant();
    public static final Clock CLOCK = Clock.fixed(NOW, ZONE);
    public static final LocalDate TODAY = LocalDate.of(2026, 12, 9);

    public static final PersonRef ANNA = PersonRef.person(1);
    public static final PersonRef BEN = PersonRef.person(2);

    /** Demo person data for the gallery until the core persons exist. */
    public record DemoPerson(PersonRef ref, String name, String initials) {
    }

    public static final List<DemoPerson> PERSONS = List.of(
            new DemoPerson(ANNA, "Anna", "AN"),
            new DemoPerson(BEN, "Ben", "BE"));

    public static final String LONG_TITLE = "Überweisung für die Klassenfahrt nach Füssen inklusive Busfahrt, "
            + "Übernachtungen und Eintritt Schloss Neuschwanstein prüfen und abschicken";

    /** The demo persons as the core provides them (same markers as the calendar demo data). */
    public static List<Person> spiPersons() {
        return List.of(new Person(1, "Anna", "AN", new PersonMarker(3, PersonMarker.Style.SOLID), 0, true),
                new Person(2, "Ben", "BE", new PersonMarker(9, PersonMarker.Style.SOLID), 1, true));
    }

    /** Widget source over {@link #items()}, as the database would answer. */
    public static TodoWidgetSource source() {
        List<TodoItem> items = items();
        return (config, now, zone) -> TodoWidgetModel.build(items, config, now, zone);
    }

    /** Widget source over {@link #layoutItems()}: long words and every due label form. */
    public static TodoWidgetSource layoutSource() {
        List<TodoItem> items = layoutItems();
        return (config, now, zone) -> TodoWidgetModel.build(items, config, now, zone);
    }

    /**
     * Items that stress the text layout of narrow widgets: long compound words that must be hyphenated
     * and every due label form (overdue since a date, overdue today with a time, today with a time,
     * tomorrow with a time, a weekday with a time, later than the upcoming days).
     */
    public static List<TodoItem> layoutItems() {
        Builder b = new Builder();
        b.add(ANNA, TodoContent.of("Steuererklärung abgeben").withDue(DueDate.on(TODAY.minusDays(2))), null,
                at(9, 9, 0));
        b.add(BEN, TodoContent.of("Fahrradschloss reparieren").withDue(DueDate.at(TODAY, LocalTime.of(12, 0))),
                null, at(2, 17, 0));
        b.add(PersonRef.SHARED, TodoContent.of("Heizungsableser-Termin bestätigen")
                .withDue(DueDate.at(TODAY, LocalTime.of(18, 0))), null, at(3, 11, 0));
        b.add(ANNA, TodoContent.of("Kindergeburtstagseinladungen verschicken")
                .withDue(DueDate.at(TODAY.plusDays(1), LocalTime.of(7, 30))), null, at(4, 10, 0));
        b.add(BEN, TodoContent.of("Elternabend Klasse 7b")
                .withDue(DueDate.at(TODAY.plusDays(6), LocalTime.of(19, 30))), null, at(5, 12, 0));
        b.add(PersonRef.SHARED, TodoContent.of("Winterreifenwechseltermin vereinbaren")
                .withDue(DueDate.on(TODAY.plusDays(12))), null, at(6, 8, 0));
        return List.copyOf(b.items);
    }

    /** A source whose read fails, for the error box. */
    public static TodoWidgetSource failingSource() {
        return (config, now, zone) -> {
            throw new IllegalStateException("database unavailable");
        };
    }

    private TodoDemoData() {
    }

    /** All demo items with ids 1..n, positions in list order per owner. */
    public static List<TodoItem> items() {
        Builder b = new Builder();
        // Anna
        b.add(ANNA, new TodoContent("Zahnarzttermin für Ben vereinbaren", null, DueDate.on(TODAY.minusDays(1)), Priority.HIGH),
                null, at(1, 9, 0));
        b.add(ANNA, new TodoContent("Bücherei: Bücher zurückgeben", "Ausweis nicht vergessen",
                DueDate.at(TODAY, LocalTime.of(18, 0)), Priority.NORMAL), null, at(5, 20, 15));
        b.add(ANNA, new TodoContent("Geschenk für Oma Käthe besorgen", null, DueDate.on(TODAY.plusDays(3)), Priority.NORMAL),
                null, at(4, 21, 0));
        b.add(ANNA, TodoContent.of("Steuererklärung: Belege sortieren"), null, at(10, 19, 30));
        b.add(ANNA, TodoContent.of("Müll rausbringen"), at(0, 7, 10), at(1, 18, 0));
        b.add(ANNA, TodoContent.of("Fenster putzen"), at(8, 16, 0), at(12, 10, 0));
        // Ben
        b.add(BEN, new TodoContent("Fahrradschloss reparieren", null, DueDate.at(TODAY, LocalTime.of(12, 0)), Priority.HIGH),
                null, at(2, 17, 0));
        b.add(BEN, TodoContent.of("Trainingstasche packen").withDue(DueDate.on(TODAY)), null, at(1, 19, 0));
        b.add(BEN, TodoContent.of("Mathe-Hausaufgaben S. 42").withDue(DueDate.on(TODAY.plusDays(1))), null, at(0, 14, 0));
        b.add(BEN, TodoContent.of(LONG_TITLE).withDue(DueDate.on(TODAY.plusDays(5))), null, at(3, 8, 0));
        b.add(BEN, TodoContent.of("Weihnachtsbaum aussuchen").withDue(DueDate.on(TODAY.plusDays(10))), null, at(6, 12, 0));
        b.add(BEN, TodoContent.of("Altglas wegbringen"), at(0, 15, 0), at(2, 10, 0));
        // shared household list
        b.add(PersonRef.SHARED, new TodoContent("Einkaufen: Milch, Brötchen, Äpfel", null, DueDate.on(TODAY), Priority.NORMAL),
                null, at(0, 8, 0));
        b.add(PersonRef.SHARED, new TodoContent("Heizungsableser-Termin bestätigen", "Termin per Mail an Hausverwaltung",
                DueDate.on(TODAY.plusDays(6)), Priority.HIGH), null, at(7, 11, 0));
        b.add(PersonRef.SHARED, TodoContent.of("Adventskalender befüllen"), at(1, 20, 0), at(9, 9, 0));
        return List.copyOf(b.items);
    }

    /** {@code hour:minute} Berlin time, {@code daysAgo} days before the demo day. */
    private static Instant at(int daysAgo, int hour, int minute) {
        return ZonedDateTime.of(TODAY.minusDays(daysAgo), LocalTime.of(hour, minute), ZONE).toInstant();
    }

    private static final class Builder {
        final List<TodoItem> items = new ArrayList<>();

        void add(PersonRef owner, TodoContent content, Instant doneAt, Instant createdAt) {
            long id = items.size() + 1L;
            long position = (items.stream().filter(i -> i.owner().equals(owner)).count() + 1) * TodoOrdering.GAP;
            items.add(new TodoItem(id, owner, content, doneAt != null, doneAt, position, createdAt, 0, 0));
        }
    }
}
