package dev.inkboard.calendar.demo;

import dev.inkboard.calendar.cache.FetchState;
import dev.inkboard.calendar.cache.SubscriptionView;
import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.PayloadDocument;
import dev.inkboard.calendar.refresh.CalendarSettings;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.person.PersonRef;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Fixed demo data of the calendar module for the screenshot gallery and widget tests: two persons'
 * calendars and a shared household calendar with weekly series (with EXDATE), all-day and multi-day
 * events, umlauts and very long titles. Expanded by the production {@link CalendarExpander}.
 *
 * <p>Clock: Wednesday 2026-12-09 17:30 Europe/Berlin (week 2026-W50), the same as the meal plan and
 * todo demo data.
 */
public final class CalendarDemoData {

    /** Wednesday, 9 December 2026, 17:30 in Berlin. */
    public static final Instant CLOCK = Instant.parse("2026-12-09T16:30:00Z");
    public static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    public static final Person ANNA = new Person(1, "Anna", "AN", new PersonMarker(3, PersonMarker.Style.SOLID), 0,
            true);
    public static final Person BEN = new Person(2, "Ben", "BE", new PersonMarker(9, PersonMarker.Style.SOLID), 1,
            true);

    public static final long ANNA_CALENDAR = 1;
    public static final long BEN_CALENDAR = 2;
    public static final long FAMILY_CALENDAR = 3;

    private static final String HEADER = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Inkboard//Demo//DE\r\n";
    private static final String FOOTER = "END:VCALENDAR\r\n";

    static final String ANNA_ICS = HEADER
            + event("anna-yoga", "Yoga", "Studio Süd", "DTSTART;TZID=Europe/Berlin:20261102T073000",
                    "DTEND;TZID=Europe/Berlin:20261102T083000",
                    "RRULE:FREQ=WEEKLY;BYDAY=MO", "EXDATE;TZID=Europe/Berlin:20261214T073000")
            + event("anna-eltern", "Elternabend und Jahreshauptversammlung des Fördervereins der Grundschule am "
                    + "Märchenwald – bitte pünktlich, es gibt Glühwein und Brötchen", "Aula",
                    "DTSTART;TZID=Europe/Berlin:20261209T190000", "DTEND;TZID=Europe/Berlin:20261209T210000")
            + event("anna-zahn", "Zahnärztin Dr. Müßig", "Praxis am Marktplatz",
                    "DTSTART;TZID=Europe/Berlin:20261210T090000", "DTEND;TZID=Europe/Berlin:20261210T094500")
            + event("anna-feier", "Weihnachtsfeier Büro", "", "DTSTART;VALUE=DATE:20261211",
                    "DTEND;VALUE=DATE:20261212")
            + event("anna-call", "Telefonat mit Jürgen", "", "DTSTART:20261209T171500Z",
                    "DTEND:20261209T174500Z")
            + FOOTER;

    static final String BEN_ICS = HEADER
            + event("ben-fussball", "Fußballtraining", "Sportplatz", "DTSTART;TZID=Europe/Berlin:20261103T150000",
                    "DTEND;TZID=Europe/Berlin:20261103T163000", "RRULE:FREQ=WEEKLY;BYDAY=TU,TH;UNTIL=20270131T230000Z")
            + event("ben-klavier", "Klavierstunde", "", "DTSTART;TZID=Europe/Berlin:20261209T140000",
                    "DTEND;TZID=Europe/Berlin:20261209T144500")
            + event("ben-fahrt", "Klassenfahrt Jugendherberge Überlingen", "", "DTSTART;VALUE=DATE:20261212",
                    "DTEND;VALUE=DATE:20261215")
            + event("ben-mathe", "Mathe-Arbeit (Brüche)", "", "DTSTART;TZID=Europe/Berlin:20261211T080000",
                    "DTEND;TZID=Europe/Berlin:20261211T093000")
            + FOOTER;

    static final String FAMILY_ICS = HEADER
            + event("family-sack", "Gelber Sack", "", "DTSTART;VALUE=DATE:20261125", "DTEND;VALUE=DATE:20261126",
                    "RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=WE")
            + event("family-oma", "Geburtstag Oma Müller", "", "DTSTART;VALUE=DATE:19501210",
                    "DTEND;VALUE=DATE:19501211", "RRULE:FREQ=YEARLY")
            + event("family-advent", "Adventskaffee bei Tante Käthe", "Heilbronn",
                    "DTSTART;TZID=Europe/Berlin:20261213T150000", "DTEND;TZID=Europe/Berlin:20261213T180000")
            + event("family-markt", "Weihnachtsmarkt", "", "DTSTART;TZID=Europe/Berlin:20261212T170000",
                    "DTEND;TZID=Europe/Berlin:20261212T200000")
            + FOOTER;

    private CalendarDemoData() {
    }

    public static List<Person> persons() {
        return List.of(ANNA, BEN);
    }

    /** All three calendars fetched 20 minutes before the clock. */
    public static InMemoryCalendarSource source() {
        return source(false);
    }

    /**
     * @param familyFailing the shared calendar's last fetch failed (it has old data)
     */
    public static InMemoryCalendarSource source(boolean familyFailing) {
        return source(CLOCK, familyFailing);
    }

    /**
     * The demo calendars as seen at another moment of the demo week (final gallery: the same events,
     * expanded and fetched relative to {@code clock}).
     *
     * @param clock         the render clock: the expansion window and the fetch times follow it
     * @param familyFailing the shared calendar's last fetch failed (it has old data)
     */
    public static InMemoryCalendarSource source(Instant clock, boolean familyFailing) {
        ExpansionWindow window = CalendarSettings.window(clock, ZONE);
        Instant fetched = clock.minus(Duration.ofMinutes(20));
        List<SubscriptionView> views = new ArrayList<>();
        List<CalendarEvent> events = new ArrayList<>();
        add(views, events, ANNA_CALENDAR, "Anna (SOGo)", ANNA.ref(), 2, ANNA_ICS, window, fetched, null, clock);
        add(views, events, BEN_CALENDAR, "Ben Schule", BEN.ref(), 8, BEN_ICS, window, fetched, null, clock);
        add(views, events, FAMILY_CALENDAR, "Familie", PersonRef.SHARED, 12, FAMILY_ICS, window,
                familyFailing ? clock.minus(Duration.ofHours(5)) : fetched,
                familyFailing ? "Fetch failed with HTTP status 503" : null, clock);
        return new InMemoryCalendarSource(views, events);
    }

    private static void add(List<SubscriptionView> views, List<CalendarEvent> events, long id, String name,
            PersonRef owner, int tone, String ics, ExpansionWindow window, Instant fetched, String error,
            Instant clock) {
        CalendarSnapshot snapshot = CalendarExpander.expand(new CalendarPayload(Long.toString(id),
                List.of(new PayloadDocument("", "", ics)), "", fetched), window);
        events.addAll(snapshot.events());
        Instant failure = error == null ? null : clock.minus(Duration.ofMinutes(10));
        FetchState state = new FetchState(null, null, failure != null ? failure : fetched, fetched, failure, error,
                error == null ? null : "HTTP_STATUS", error == null ? 0 : 3, window, fetched, snapshot.events().size(),
                snapshot.problems().size(), List.of());
        views.add(new SubscriptionView(id, name, owner, tone, true, 30, 0, state));
    }

    private static String event(String uid, String title, String location, String... lines) {
        StringBuilder text = new StringBuilder("BEGIN:VEVENT\r\nUID:").append(uid).append("@demo.inkboard\r\n")
                .append("DTSTAMP:20261201T000000Z\r\n").append("SUMMARY:").append(title).append("\r\n");
        if (!location.isEmpty()) {
            text.append("LOCATION:").append(location).append("\r\n");
        }
        for (String line : lines) {
            text.append(line).append("\r\n");
        }
        return text.append("END:VEVENT\r\n").toString();
    }
}
