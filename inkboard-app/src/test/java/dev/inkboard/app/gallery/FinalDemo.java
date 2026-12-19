package dev.inkboard.app.gallery;

import dev.inkboard.calendar.cache.CalendarSource;
import dev.inkboard.calendar.demo.CalendarDemoData;
import dev.inkboard.calendar.demo.InMemoryCalendarSource;
import dev.inkboard.calendar.widget.AgendaWidget;
import dev.inkboard.calendar.widget.TodayWidget;
import dev.inkboard.calendar.widget.WeekWidget;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.mealplan.demo.MealPlanDemoData;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.widget.MealWeekWidget;
import dev.inkboard.mealplan.widget.MealWidgetConfig;
import dev.inkboard.mealplan.widget.MealWidgetData;
import dev.inkboard.mealplan.widget.MealWidgetModel;
import dev.inkboard.mealplan.widget.MealWidgetView;
import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.doc.TextSize;
import dev.inkboard.messages.schedule.Schedule;
import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.store.MessageService;
import dev.inkboard.messages.widget.MessageWidget;
import dev.inkboard.messages.widget.RefreshCounter;
import dev.inkboard.photo.convert.PhotoConversions;
import dev.inkboard.photo.demo.PhotoDemoData;
import dev.inkboard.photo.store.PhotoLibrary;
import dev.inkboard.photo.widget.PhotoWidget;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.person.Person;
import dev.inkboard.todo.demo.TodoDemoData;
import dev.inkboard.todo.widget.TodoListWidget;
import dev.inkboard.todo.widget.TodoWidgetModel;
import dev.inkboard.todo.widget.TodoWidgetSource;
import dev.inkboard.transit.demo.TransitDemoData;
import dev.inkboard.transit.widget.DeparturesWidget;
import dev.inkboard.waste.demo.InMemoryWasteSource;
import dev.inkboard.waste.demo.WasteDemoData;
import dev.inkboard.waste.widget.WasteNextWidget;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.MosmixForecastSource;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.station.StationCatalog;
import dev.inkboard.weather.widget.CurrentWeatherWidget;
import dev.inkboard.weather.widget.ForecastWeatherWidget;
import dev.inkboard.weather.widget.HourlyWeatherWidget;
import dev.inkboard.weather.widget.SunMoonWidget;
import dev.inkboard.weather.widget.WeatherData;
import dev.inkboard.weather.widget.WeatherLookup;
import dev.inkboard.wifi.demo.WifiDemoData;
import dev.inkboard.wifi.widget.WifiQrWidget;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The fixed demo data set of the final screenshot gallery (M9): one household (Anna and Ben), one demo week
 * (2026-W50, Lauffen am Neckar), fixed clocks on Wednesday 9 December 2026. Built on the modules' demo data
 * ({@link CalendarDemoData}, {@link TransitDemoData}, {@link MealPlanDemoData}, {@link TodoDemoData}, the DWD
 * fixture of station Q246) and served to the production widgets through their data interfaces, so every
 * picture goes through the production renderer.
 *
 * <p>Each data source can be switched to the states the edge cases need ({@link Data}).
 */
final class FinalDemo {

    static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
    static final LocalDate DAY = LocalDate.of(2026, 12, 9);
    /** Wednesday 06:32: inside the transit windows of Anna (06:15–07:45), Ben (06:30–08:00) and bus 664. */
    static final Instant MORNING = at(6, 32);
    /** Wednesday 10:00: outside every transit window (Ben's lunch window 12:30 is next). */
    static final Instant LATE_MORNING = at(10, 0);
    /** Wednesday 12:15: daylight for the weather widgets alone. */
    static final Instant NOON = at(12, 15);
    /** Wednesday 17:30: the clock of the modules' own demo data (calendar, meal plan, to-dos). */
    static final Instant EVENING = at(17, 30);

    /** Lauffen am Neckar. */
    static final double LATITUDE = 49.07;
    static final double LONGITUDE = 9.15;

    private static final Path DWD = Path.of("..", "inkboard-module-weather", "src", "test", "resources", "dwd");

    /** State of a data source in a picture. */
    enum Calendar { NORMAL, FAMILY_FAILING, NONE }

    enum Weather { FRESH, STALE, MISSING, NO_LOCATION }

    enum Transit { FRESH, STALE, DOWN }

    enum Meals { NORMAL, EMPTY, FAILING }

    enum Todos { NORMAL, EMPTY, FAILING }

    enum Messages { NORMAL, NONE }

    /** Waste collection: the demo calendar, the demo calendar a day earlier (a pickup today), none, unreachable. */
    enum Waste { NORMAL, PICKUP_TODAY, EMPTY, UNREACHABLE }

    /** The states of all data sources of one picture. */
    record Data(Calendar calendar, Weather weather, Transit transit, Meals meals, Todos todos, Messages messages,
            Waste waste) {

        Data(Calendar calendar, Weather weather, Transit transit, Meals meals, Todos todos, Messages messages) {
            this(calendar, weather, transit, meals, todos, messages, Waste.NORMAL);
        }

        Data withWaste(Waste value) {
            return new Data(calendar, weather, transit, meals, todos, messages, value);
        }

        static final Data NORMAL = new Data(Calendar.NORMAL, Weather.FRESH, Transit.FRESH, Meals.NORMAL,
                Todos.NORMAL, Messages.NORMAL);
        static final Data EMPTY = new Data(Calendar.NONE, Weather.NO_LOCATION, Transit.FRESH, Meals.EMPTY,
                Todos.EMPTY, Messages.NONE);
        static final Data STALE = new Data(Calendar.FAMILY_FAILING, Weather.STALE, Transit.STALE, Meals.NORMAL,
                Todos.NORMAL, Messages.NORMAL);
        static final Data FAILING = new Data(Calendar.NORMAL, Weather.MISSING, Transit.DOWN, Meals.FAILING,
                Todos.FAILING, Messages.NORMAL);

        boolean located() {
            return weather != Weather.NO_LOCATION;
        }

        /** Human readable deviations from the normal data (index captions). */
        String caption() {
            if (equals(NORMAL)) {
                return "demo data, all sources fresh";
            }
            StringBuilder text = new StringBuilder();
            append(text, calendar != Calendar.NORMAL, "calendar " + label(calendar));
            append(text, weather != Weather.FRESH, "weather " + label(weather));
            append(text, transit != Transit.FRESH, "transit " + label(transit));
            append(text, meals != Meals.NORMAL, "meal plan " + label(meals));
            append(text, todos != Todos.NORMAL, "to-dos " + label(todos));
            append(text, messages != Messages.NORMAL, "messages " + label(messages));
            append(text, waste != Waste.NORMAL, "waste collection " + label(waste));
            return text.toString();
        }

        private static void append(StringBuilder text, boolean when, String part) {
            if (when) {
                text.append(text.isEmpty() ? "" : ", ").append(part);
            }
        }

        private static String label(Enum<?> value) {
            return switch (value.name()) {
                case "FAMILY_FAILING" -> "shared calendar failing for 5 h";
                case "NONE" -> "none set up";
                case "STALE" -> "stale (source unreachable)";
                case "MISSING" -> "never fetched, DWD unreachable";
                case "NO_LOCATION" -> "target without location";
                case "DOWN" -> "provider down, nothing cached";
                case "EMPTY" -> "empty";
                case "PICKUP_TODAY" -> "pickup today";
                case "UNREACHABLE" -> "calendar never reachable";
                case "FAILING" -> "database read fails";
                default -> value.name().toLowerCase(Locale.ROOT);
            };
        }
    }

    private FinalDemo() {
    }

    static Instant at(int hour, int minute) {
        return LocalDateTime.of(DAY, LocalTime.of(hour, minute)).atZone(ZONE).toInstant();
    }

    static List<Person> persons() {
        return CalendarDemoData.persons();
    }

    /** Every widget type of every module, on the data of a picture. */
    static List<WidgetType> widgets(Data data, Instant clock) {
        CalendarSource calendars = switch (data.calendar()) {
            case NORMAL -> CalendarDemoData.source(clock, false);
            case FAMILY_FAILING -> CalendarDemoData.source(clock, true);
            case NONE -> new InMemoryCalendarSource(List.of(), List.of());
        };
        WeatherLookup weather = weather(data.weather());
        RefreshCounter counter = new RefreshCounter();
        return List.of(new ClockWidget(), new TextWidget(), new BatteryWidget(),
                new AgendaWidget(calendars), new TodayWidget(calendars), new WeekWidget(calendars),
                new CurrentWeatherWidget(weather), new HourlyWeatherWidget(weather), new ForecastWeatherWidget(weather),
                new MealWeekWidget(meals(data.meals())),
                new TodoListWidget(todos(data.todos())),
                new DeparturesWidget(TransitDemoData.source(switch (data.transit()) {
                    case FRESH -> TransitDemoData.Scenario.FRESH;
                    case STALE -> TransitDemoData.Scenario.STALE;
                    case DOWN -> TransitDemoData.Scenario.DOWN;
                }, clock)),
                new MessageWidget(messageService(data.messages() == Messages.NORMAL ? messages() : List.of()),
                        counter),
                new SunMoonWidget(),
                new WifiQrWidget(WifiDemoData.source()),
                new WasteNextWidget(new InMemoryWasteSource(waste(data.waste(), clock))),
                new PhotoWidget(PHOTOS, PHOTO_CONVERSIONS, new dev.inkboard.photo.widget.RefreshCounter()));
    }

    // ---------------------------------------------------------------- waste collection

    private static dev.inkboard.waste.widget.WasteData waste(Waste state, Instant clock) {
        LocalDate today = clock.atZone(ZONE).toLocalDate();
        Instant fetched = clock.minusSeconds(4 * 3600);
        return switch (state) {
            case NORMAL -> WasteDemoData.data(today, fetched);
            // the demo puts a yellow bag on the day after its date: a day earlier, that is today
            case PICKUP_TODAY -> WasteDemoData.data(today.minusDays(1), fetched);
            case EMPTY -> WasteDemoData.empty(fetched);
            case UNREACHABLE -> WasteDemoData.unreachable(fetched);
        };
    }

    // ---------------------------------------------------------------- photos

    /** Three drawn demo photos (sunset, vineyard, family outing with Anna and Ben), converted once per size. */
    static final PhotoLibrary PHOTOS = PhotoDemoData.library();
    static final PhotoConversions PHOTO_CONVERSIONS = new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, null);

    // ---------------------------------------------------------------- weather

    private static Station station;
    private static Forecast forecast;

    /**
     * DWD MOSMIX_L of station Q246 Neckarwestheim (nearest to Lauffen), run 2026-12-06 09 UTC: covers the whole
     * demo week. Shown as fetched 20 minutes before the clock (fresh) or 5 hours before (stale).
     */
    private static synchronized void loadWeather() {
        if (forecast != null) {
            return;
        }
        try {
            station = StationCatalog.parse(Files.readAllBytes(DWD.resolve("mosmix_stationskatalog.cfg")))
                    .byId("Q246").orElseThrow();
            forecast = MosmixForecastSource.parse(station, Files.readAllBytes(DWD.resolve("MOSMIX_L_LATEST_Q246.kmz")),
                    Instant.parse("2026-12-06T10:20:00Z"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The fixture's steps as a run issued 3 hours before {@code issuedBefore} (truncated to the hour): the
     * values for the demo week are the fixture's own (it covers 2026-12-06 10 UTC to 2026-12-16 09 UTC), only
     * the run is presented as a recent one, so the footer does not flag a 3-day-old run as stale.
     */
    private static Forecast forecastAt(Instant issuedBefore, Instant fetchedAt) {
        Instant issue = issuedBefore.truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(3));
        return new Forecast(station, issue, fetchedAt, forecast.steps());
    }

    private static WeatherLookup weather(Weather state) {
        loadWeather();
        RefreshPolicy policy = RefreshPolicy.defaults();
        return switch (state) {
            case FRESH -> ctx -> {
                Instant now = ctx.clock().instant();
                Forecast shown = forecastAt(now, now.minus(Duration.ofMinutes(20)));
                return WeatherData.of(station, new ForecastSnapshot(Optional.of(shown), ForecastSnapshot.Status.FRESH,
                        Duration.ofMinutes(20), shown.fetchedAt(), null, false), policy);
            };
            case STALE -> ctx -> {
                Instant now = ctx.clock().instant();
                Forecast shown = forecastAt(now.minus(Duration.ofHours(5)), now.minus(Duration.ofHours(5)));
                return WeatherData.of(station, new ForecastSnapshot(Optional.of(shown), ForecastSnapshot.Status.STALE,
                        Duration.ofHours(5), now.minusSeconds(600), "HTTP 503", false), policy);
            };
            case MISSING -> ctx -> WeatherData.of(station, new ForecastSnapshot(Optional.empty(),
                    ForecastSnapshot.Status.MISSING, null, ctx.clock().instant(), "HTTP 503", false), policy);
            case NO_LOCATION -> ctx -> WeatherData.problem(WeatherData.Problem.NO_LOCATION, policy);
        };
    }

    // ---------------------------------------------------------------- meal plan

    /** The meal plan demo data (2026-W49 to W51) as the database would answer, through the production model. */
    private static MealWidgetData meals(Meals state) {
        List<MealSlot> slots = MealPlanDemoData.slots();
        List<MealEntry> entries = state == Meals.EMPTY ? List.of() : MealPlanDemoData.entries();
        return new MealWidgetData() {
            @Override
            public List<MealSlot> slots() {
                failIf();
                return slots;
            }

            @Override
            public MealWidgetView view(MealWidgetConfig config, Instant now, ZoneId zone, Locale locale) {
                failIf();
                var range = config.range().resolve(now, zone);
                Collection<MealEntry> shown = entries.stream().filter(e -> range.contains(e.date())).toList();
                return MealWidgetModel.build(shown, slots, config, now, zone, locale);
            }

            private void failIf() {
                if (state == Meals.FAILING) {
                    throw new IllegalStateException("database unavailable");
                }
            }
        };
    }

    // ---------------------------------------------------------------- to-dos

    private static TodoWidgetSource todos(Todos state) {
        return switch (state) {
            case NORMAL -> TodoDemoData.source();
            case EMPTY -> (config, now, zone) -> TodoWidgetModel.build(List.of(), config, now, zone);
            case FAILING -> TodoDemoData.failingSource();
        };
    }

    // ---------------------------------------------------------------- messages

    static final String WELCOME_DE = "10000000-0000-4000-8000-000000000001";
    static final String WELCOME_EN = "10000000-0000-4000-8000-000000000002";
    static final String BEN_DE = "10000000-0000-4000-8000-000000000003";
    static final String BEN_EN = "10000000-0000-4000-8000-000000000004";
    static final String ANNA_DE = "10000000-0000-4000-8000-000000000005";
    static final String ANNA_EN = "10000000-0000-4000-8000-000000000006";
    static final String SYMBOLS_DE = "10000000-0000-4000-8000-000000000007";
    static final String SYMBOLS_EN = "10000000-0000-4000-8000-000000000008";
    static final String LONG_DE = "10000000-0000-4000-8000-000000000009";

    static String message(String de, String en, String locale) {
        return locale.startsWith("en") ? en : de;
    }

    private static Run r(String text, String style, TextSize size) {
        return new Run(text, style.contains("b"), style.contains("i"), style.contains("u"), size);
    }

    static List<Message> messages() {
        return List.of(
                message(WELCOME_DE, "Guten Morgen", List.of(), RichDocument.of(
                        Paragraph.of(Align.CENTER, r("Guten Morgen, ", "b", TextSize.XL), r("ihr zwei!", "bi", TextSize.XL)),
                        Paragraph.of(Align.CENTER, r("Heute: ", "", TextSize.M), r("Gelber Sack", "u", TextSize.M),
                                r(" raus und Brotdosen nicht vergessen.", "", TextSize.M)),
                        Paragraph.of(Align.RIGHT, r("– Mama", "i", TextSize.S)))),
                message(WELCOME_EN, "Good morning", List.of(), RichDocument.of(
                        Paragraph.of(Align.CENTER, r("Good morning, ", "b", TextSize.XL), r("you two!", "bi", TextSize.XL)),
                        Paragraph.of(Align.CENTER, r("Today: put the ", "", TextSize.M), r("yellow bag", "u", TextSize.M),
                                r(" out and take your lunch boxes.", "", TextSize.M)),
                        Paragraph.of(Align.RIGHT, r("– Mum", "i", TextSize.S)))),
                message(BEN_DE, "Ben Mathe", List.of(2L), RichDocument.of(
                        Paragraph.of(Align.CENTER, r("Viel Erfolg, Ben!", "b", TextSize.XL)),
                        Paragraph.of(Align.CENTER, r("Freitag ist die Mathe-Arbeit – du schaffst das ★", "", TextSize.L)))),
                message(BEN_EN, "Ben maths", List.of(2L), RichDocument.of(
                        Paragraph.of(Align.CENTER, r("Good luck, Ben!", "b", TextSize.XL)),
                        Paragraph.of(Align.CENTER, r("Maths test on Friday – you can do it ★", "", TextSize.L)))),
                message(ANNA_DE, "Danke Anna", List.of(1L), RichDocument.of(
                        Paragraph.of(Align.CENTER, r("Danke fürs Kochen ♥", "b", TextSize.L)),
                        Paragraph.of(Align.CENTER, r("Die Käsespätzle waren großartig.", "i", TextSize.M)))),
                message(ANNA_EN, "Thanks Anna", List.of(1L), RichDocument.of(
                        Paragraph.of(Align.CENTER, r("Thanks for cooking ♥", "b", TextSize.L)),
                        Paragraph.of(Align.CENTER, r("The cheese spaetzle were great.", "i", TextSize.M)))),
                message(SYMBOLS_DE, "Symbole", List.of(), RichDocument.of(
                        Paragraph.of(Align.CENTER, r("♥ ★ ☀", "", TextSize.XL)),
                        Paragraph.of(Align.CENTER, r("Schönes Wochenende ", "b", TextSize.L), r("☀", "", TextSize.L)),
                        Paragraph.bullet(r("♥ für Oma Müller zum Geburtstag", "", TextSize.M)),
                        Paragraph.bullet(r("★ Weihnachtsmarkt am Samstag", "", TextSize.M)))),
                message(SYMBOLS_EN, "Symbols", List.of(), RichDocument.of(
                        Paragraph.of(Align.CENTER, r("♥ ★ ☀", "", TextSize.XL)),
                        Paragraph.of(Align.CENTER, r("Have a lovely weekend ", "b", TextSize.L), r("☀", "", TextSize.L)),
                        Paragraph.bullet(r("♥ for Grandma Müller's birthday", "", TextSize.M)),
                        Paragraph.bullet(r("★ Christmas market on Saturday", "", TextSize.M)))),
                message(LONG_DE, "Wochenplan", List.of(), RichDocument.of(
                        Paragraph.of(Align.LEFT, r("Liebe Familie,", "b", TextSize.L)),
                        Paragraph.of(Align.LEFT, r("diese Woche ist viel los: Donnerstag kommt der Schornsteinfeger "
                                + "zwischen acht und zehn Uhr, am Freitag schreibt Ben die Mathe-Arbeit und am Samstag "
                                + "fährt er ins Schullandheim nach Überlingen. Bitte denkt an die Brotdosen, die "
                                + "Turnbeutel und an die Blumen auf dem Balkon. Übrigens: Die Äpfel im Keller müssen "
                                + "bald gegessen werden, sonst werden sie schrumpelig.", "", TextSize.M)),
                        Paragraph.bullet(r("Freitag: Pizza-Abend", "", TextSize.M)),
                        Paragraph.bullet(r("Sonntag: Adventskaffee bei Tante Käthe", "", TextSize.M)),
                        Paragraph.of(Align.RIGHT, r("Euer Papa ♥", "i", TextSize.M)))));
    }

    private static Message message(String id, String title, List<Long> addressees, RichDocument content) {
        return new Message(id, title, content, true, List.of(), addressees, Schedule.ALWAYS, 1, Instant.EPOCH,
                Instant.EPOCH);
    }

    /** A message service that serves fixed messages without a database. */
    private static MessageService messageService(List<Message> messages) {
        return new MessageService() {
            @Override
            public List<Message> messages() {
                return messages;
            }

            @Override
            public List<Message> enabledMessages() {
                return messages.stream().filter(Message::enabled).toList();
            }

            @Override
            public Optional<Message> find(String id) {
                return messages.stream().filter(m -> m.id().equals(id)).findFirst();
            }

            @Override
            public List<String> tags() {
                return List.of();
            }
        };
    }
}
