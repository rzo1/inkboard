package dev.inkboard.app.gallery;

import static dev.inkboard.app.gallery.FinalDemo.EVENING;
import static dev.inkboard.app.gallery.FinalDemo.LATE_MORNING;
import static dev.inkboard.app.gallery.FinalDemo.MORNING;
import static dev.inkboard.app.gallery.FinalDemo.NOON;

import dev.inkboard.app.gallery.FinalDemo.Data;
import dev.inkboard.calendar.widget.AgendaWidget;
import dev.inkboard.calendar.widget.TodayWidget;
import dev.inkboard.calendar.widget.WeekWidget;
import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.FooterSettings.Corner;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.mealplan.widget.MealWeekWidget;
import dev.inkboard.messages.widget.MessageWidget;
import dev.inkboard.photo.demo.PhotoDemoData;
import dev.inkboard.photo.widget.PhotoWidget;
import dev.inkboard.todo.widget.TodoListWidget;
import dev.inkboard.transit.widget.DeparturesWidget;
import dev.inkboard.waste.widget.WasteNextWidget;
import dev.inkboard.weather.widget.CurrentWeatherWidget;
import dev.inkboard.weather.widget.ForecastWeatherWidget;
import dev.inkboard.weather.widget.HourlyWeatherWidget;
import dev.inkboard.weather.widget.SunMoonWidget;
import dev.inkboard.wifi.demo.WifiDemoData;
import dev.inkboard.wifi.widget.WifiQrWidget;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The curated pictures of the final gallery: every widget alone (small / medium / large), the four realistic
 * pages (morning, evening, week, family) in portrait and landscape, German and English, and the edge cases.
 * Portrait has a 12 × 16 grid, landscape (90°) 12 × 9 (with the footer band; see {@code GridGeometry}).
 */
final class FinalShots {

    static final String ALONE = "Widgets alone";
    static final String PAGES = "Pages";
    static final String EDGE = "Edge cases";
    static final String PLAYLIST = "Playlist dates";

    static final List<String> LOCALES = List.of("de-DE", "en-GB");

    /**
     * One picture.
     *
     * @param section  {@link #ALONE}, {@link #PAGES} or {@link #EDGE}
     * @param group    sub-heading in the index
     * @param layout   layout name for the caption
     * @param battery  last reported battery level in percent
     * @param charging last reported charging state
     */
    record Shot(String section, String group, String name, String layout, String caption, String locale,
            int rotation, Instant clock, FooterSettings footer, int battery, boolean charging, Data data,
            List<WidgetData> widgets) {

        Shot {
            widgets = List.copyOf(widgets);
        }

        String file() {
            return name + ".png";
        }

        boolean landscape() {
            return rotation == 90 || rotation == 270;
        }

        String orientation() {
            return landscape() ? "landscape (" + rotation + "°)" : "portrait";
        }

        Shot withFooter(FooterSettings value) {
            return new Shot(section, group, name, layout, caption, locale, rotation, clock, value, battery, charging,
                    data, widgets);
        }

        Shot withRotation(int degrees) {
            return new Shot(section, group, name, layout, caption, locale, degrees, clock, footer, battery, charging,
                    data, widgets);
        }

        Shot withBattery(int level, boolean isCharging) {
            return new Shot(section, group, name, layout, caption, locale, rotation, clock, footer, level, isCharging,
                    data, widgets);
        }
    }

    private FinalShots() {
    }

    static List<Shot> all() {
        List<Shot> shots = new ArrayList<>();
        alone(shots);
        pages(shots);
        edgeCases(shots);
        visitDay(shots);
        wasteShots(shots);
        return List.copyOf(shots);
    }

    // ------------------------------------------------------------------ widgets alone

    private record Alone(String type, Instant clock, String config, int[][] sizes, String what) {
    }

    private static void alone(List<Shot> shots) {
        String[] labels = {"small", "medium", "large"};
        List<Alone> widgets = List.of(
                new Alone(ClockWidget.ID, EVENING, "{}", new int[][] {{3, 2}, {6, 3}, {12, 4}}, "date and time"),
                new Alone(BatteryWidget.ID, EVENING, "{\"showLastSeen\":true}", new int[][] {{3, 1}, {4, 2}, {6, 3}},
                        "battery 71 %, last seen"),
                new Alone(TextWidget.ID, EVENING, "{\"text\":\"Einkaufen: Äpfel, Öl, Brötchen und Grüße an Jürgen\","
                        + "\"size\":\"large\",\"border\":true}", new int[][] {{3, 2}, {6, 3}, {12, 4}}, "note"),
                new Alone(TodayWidget.ID, EVENING, "{}", new int[][] {{4, 4}, {6, 6}, {12, 8}},
                        "today's events of all calendars"),
                new Alone(AgendaWidget.ID, EVENING, "{\"showLocation\":true}", new int[][] {{4, 6}, {6, 9}, {12, 13}},
                        "next 7 days"),
                new Alone(WeekWidget.ID, EVENING, "{}", new int[][] {{6, 6}, {12, 7}, {12, 13}}, "week Mon–Sun"),
                new Alone(CurrentWeatherWidget.ID, NOON, "{}", new int[][] {{3, 2}, {6, 3}, {12, 5}},
                        "current conditions"),
                new Alone(HourlyWeatherWidget.ID, NOON, "{}", new int[][] {{4, 2}, {12, 3}, {12, 5}}, "hourly strip"),
                new Alone(ForecastWeatherWidget.ID, NOON, "{}", new int[][] {{4, 3}, {12, 4}, {12, 8}},
                        "multi-day forecast"),
                new Alone(MealWeekWidget.ID, EVENING, "{}", new int[][] {{4, 5}, {6, 7}, {12, 8}},
                        "current week, today highlighted"),
                new Alone(TodoListWidget.ID, EVENING, "{\"done\":\"recent\"}", new int[][] {{4, 5}, {6, 8}, {12, 13}},
                        "open to-dos of everybody, recently done struck through"),
                new Alone(DeparturesWidget.ID, MORNING, "{}", new int[][] {{4, 4}, {8, 6}, {12, 11}},
                        "boards of all three commutes"),
                new Alone(MessageWidget.ID, EVENING, "{\"mode\":\"fixed\",\"message\":\"" + FinalDemo.WELCOME_DE
                        + "\",\"border\":true}", new int[][] {{4, 2}, {6, 4}, {12, 7}}, "fixed message"),
                new Alone(SunMoonWidget.ID, EVENING, "{\"showTwilight\":true,\"showMoonTimes\":true}",
                        new int[][] {{3, 2}, {6, 3}, {6, 8}}, "sun and moon over Lauffen (computed offline)"),
                new Alone(WifiQrWidget.ID, EVENING, "{\"network\":\"" + WifiDemoData.GUEST
                        + "\",\"showPassword\":true}", new int[][] {{3, 3}, {6, 4}, {12, 9}},
                        "guest Wi-Fi as a QR code with network name and password"),
                new Alone(WasteNextWidget.ID, EVENING, "{}", new int[][] {{4, 3}, {6, 5}, {12, 6}},
                        "next pickups with the evening banner"),
                new Alone(PhotoWidget.ID, EVENING, "{\"mode\":\"fixed\",\"photo\":\"" + PhotoDemoData.OUTING
                        + "\",\"showDate\":true}", new int[][] {{4, 4}, {6, 6}, {12, 10}},
                        "photo of the day (color photo converted on the server), caption band with date and persons"));
        for (Alone widget : widgets) {
            for (int i = 0; i < 3; i++) {
                int[] size = widget.sizes()[i];
                String config = widget.config();
                if (widget.type().equals(DeparturesWidget.ID) && i == 2) {
                    config = "{\"style\":\"large\"}";
                }
                if (widget.type().equals(SunMoonWidget.ID) && i == 2) {
                    config = "{\"style\":\"large\",\"showTwilight\":true,\"showSolarNoon\":true,"
                            + "\"showMoonTimes\":true}";
                }
                String name = "alone-" + widget.type().replace('.', '-') + "-" + labels[i];
                shots.add(new Shot(ALONE, widget.type(), name, "one widget", widget.what() + ", " + labels[i],
                        "de-DE", 0, widget.clock(), FooterSettings.DEFAULT, 71, false, Data.NORMAL,
                        List.of(w(widget.type(), 0, 0, size[0], size[1], config))));
            }
        }
    }

    // ------------------------------------------------------------------ pages

    private static void pages(List<Shot> shots) {
        for (String locale : LOCALES) {
            String lang = locale.substring(0, 2);
            shots.add(page("Morning page", "page-morning-portrait-" + lang, locale, 0, MORNING,
                    "Clock, current weather, departures of Anna (to Heilbronn) and Ben (to Stuttgart) with "
                            + "'leave in', bus 664, hourly weather, today's calendar", morningPortrait()));
            shots.add(page("Morning page", "page-morning-landscape-" + lang, locale, 90, MORNING,
                    "Landscape morning: clock and weather on top, both persons' boards and today below",
                    morningLandscape()));
            shots.add(page("Evening page", "page-evening-portrait-" + lang, locale, 0, EVENING,
                    "Meal plan of the week, open to-dos, the rest of today and tomorrow (agenda of 2 days)",
                    eveningPortrait()));
            shots.add(page("Evening page", "page-evening-landscape-" + lang, locale, 90, EVENING,
                    "Landscape evening: agenda today + tomorrow, meal plan, to-dos", eveningLandscape()));
            shots.add(page("Week overview", "page-week-portrait-" + lang, locale, 0, EVENING,
                    "Calendar week, meal plan week as a table, 7-day forecast", weekPortrait()));
            shots.add(page("Week overview", "page-week-landscape-" + lang, locale, 90, EVENING,
                    "Landscape week: calendar week, meal plan, forecast", weekLandscape()));
            shots.add(page("Family page", "page-family-portrait-" + lang, locale, 0, EVENING,
                    "Person markers everywhere: messages addressed to Ben and Anna, each person's agenda and "
                            + "to-dos side by side, the shared household calendar's week below", familyPortrait(locale)));
            shots.add(page("Family page", "page-family-landscape-" + lang, locale, 90, EVENING,
                    "Landscape family page: one half per person (messages, agenda, to-dos)",
                    familyLandscape(locale)));
        }
    }

    private static Shot page(String group, String name, String locale, int rotation, Instant clock, String caption,
            List<WidgetData> widgets) {
        return new Shot(PAGES, group, name, group, caption, locale, rotation, clock, FooterSettings.DEFAULT, 71, false,
                Data.NORMAL, widgets);
    }

    static List<WidgetData> morningPortrait() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 7, 3, "{}"),
                w(CurrentWeatherWidget.ID, 7, 0, 5, 3, "{\"showDetails\":false}"),
                w(DeparturesWidget.ID, 0, 3, 6, 4, "{\"commutes\":[\"1\"]}"),
                w(DeparturesWidget.ID, 6, 3, 6, 4, "{\"commutes\":[\"2\"]}"),
                w(DeparturesWidget.ID, 0, 7, 12, 2, "{\"commutes\":[\"3\"]}"),
                w(HourlyWeatherWidget.ID, 0, 9, 12, 3, "{\"hours\":8}"),
                w(TodayWidget.ID, 0, 12, 12, 4, "{}"));
    }

    static List<WidgetData> morningLandscape() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 6, 2, "{}"),
                w(CurrentWeatherWidget.ID, 6, 0, 6, 2, "{\"showDetails\":false}"),
                w(DeparturesWidget.ID, 0, 2, 4, 4, "{\"commutes\":[\"1\"]}"),
                w(DeparturesWidget.ID, 4, 2, 4, 4, "{\"commutes\":[\"2\",\"3\"]}"),
                w(TodayWidget.ID, 8, 2, 4, 7, "{}"),
                w(HourlyWeatherWidget.ID, 0, 6, 8, 3, "{\"hours\":6}"));
    }

    static List<WidgetData> eveningPortrait() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                w(MealWeekWidget.ID, 0, 2, 12, 6, "{}"),
                w(TodoListWidget.ID, 0, 8, 6, 8, "{\"textSize\":\"small\",\"maxItems\":12}"),
                w(AgendaWidget.ID, 6, 8, 6, 8, "{\"daysAhead\":2}"));
    }

    static List<WidgetData> eveningLandscape() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 4, 2, "{}"),
                w(AgendaWidget.ID, 0, 2, 4, 7, "{\"daysAhead\":2}"),
                w(MealWeekWidget.ID, 4, 0, 8, 5, "{}"),
                w(TodoListWidget.ID, 4, 5, 8, 4, "{\"textSize\":\"small\"}"));
    }

    static List<WidgetData> weekPortrait() {
        return List.of(
                w(WeekWidget.ID, 0, 0, 12, 5, "{}"),
                w(MealWeekWidget.ID, 0, 5, 12, 7, "{\"style\":\"table\",\"slots\":[\"lunch\",\"dinner\"]}"),
                w(ForecastWeatherWidget.ID, 0, 12, 12, 4, "{\"days\":7}"));
    }

    static List<WidgetData> weekLandscape() {
        return List.of(
                w(WeekWidget.ID, 0, 0, 12, 4, "{}"),
                w(MealWeekWidget.ID, 0, 4, 7, 5, "{\"slots\":[\"lunch\",\"dinner\"]}"),
                w(ForecastWeatherWidget.ID, 7, 4, 5, 5, "{\"days\":5,\"layout\":\"rows\"}"));
    }

    static List<WidgetData> familyPortrait(String locale) {
        return List.of(
                w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                w(MessageWidget.ID, 0, 2, 7, 3, fixed(FinalDemo.message(FinalDemo.BEN_DE, FinalDemo.BEN_EN, locale))),
                w(MessageWidget.ID, 7, 2, 5, 3, fixed(FinalDemo.message(FinalDemo.ANNA_DE, FinalDemo.ANNA_EN, locale))),
                w(AgendaWidget.ID, 0, 5, 6, 4, "{\"persons\":[\"1\"],\"includeShared\":false,\"daysAhead\":4}"),
                w(AgendaWidget.ID, 6, 5, 6, 4, "{\"persons\":[\"2\"],\"includeShared\":false,\"daysAhead\":4}"),
                w(TodoListWidget.ID, 0, 9, 6, 4, "{\"persons\":[\"1\"],\"includeShared\":false,"
                        + "\"textSize\":\"small\",\"done\":\"recent\"}"),
                w(TodoListWidget.ID, 6, 9, 6, 4, "{\"persons\":[\"2\"],\"includeShared\":false,"
                        + "\"textSize\":\"small\",\"done\":\"recent\"}"),
                w(WeekWidget.ID, 0, 13, 12, 3, "{\"calendars\":[\"3\"]}"));
    }

    static List<WidgetData> familyLandscape(String locale) {
        return List.of(
                w(MessageWidget.ID, 0, 0, 6, 2, fixed(FinalDemo.message(FinalDemo.BEN_DE, FinalDemo.BEN_EN, locale))),
                w(MessageWidget.ID, 6, 0, 6, 2, fixed(FinalDemo.message(FinalDemo.ANNA_DE, FinalDemo.ANNA_EN, locale))),
                w(AgendaWidget.ID, 0, 2, 6, 3, "{\"persons\":[\"1\"],\"includeShared\":false,\"daysAhead\":4}"),
                w(AgendaWidget.ID, 6, 2, 6, 3, "{\"persons\":[\"2\"],\"includeShared\":false,\"daysAhead\":4}"),
                w(TodoListWidget.ID, 0, 5, 6, 4, "{\"persons\":[\"1\"],\"includeShared\":false,"
                        + "\"textSize\":\"small\",\"done\":\"recent\"}"),
                w(TodoListWidget.ID, 6, 5, 6, 4, "{\"persons\":[\"2\"],\"includeShared\":false,"
                        + "\"textSize\":\"small\",\"done\":\"recent\"}"));
    }

    // ------------------------------------------------------------------ edge cases

    private static void edgeCases(List<Shot> shots) {
        shots.add(edge("Very long titles", "edge-long-titles-de", "de-DE", MORNING, Data.NORMAL,
                "Long calendar title (Elternabend …), long to-do title, long meal (Friday lunch), long message: "
                        + "wrapped, ellipsized or shrunk, never overflowing", List.of(
                        w(TodayWidget.ID, 0, 0, 6, 5, "{}"),
                        w(TodoListWidget.ID, 6, 0, 6, 5, "{\"persons\":[\"2\"],\"includeShared\":false}"),
                        w(MealWeekWidget.ID, 0, 5, 12, 5, "{\"slots\":[\"lunch\"]}"),
                        w(MessageWidget.ID, 0, 10, 12, 6, fixed(FinalDemo.LONG_DE)))));
        shots.add(edge("Umlauts", "edge-umlauts-de", "de-DE", EVENING, Data.NORMAL,
                "Umlauts and ß in every widget: note, agenda (Zahnärztin Dr. Müßig), meal plan, to-dos", List.of(
                        w(TextWidget.ID, 0, 0, 12, 3, "{\"text\":\"Größe, Übermorgen, Straße, Äpfel, Öl – ÄÖÜ äöü ß "
                                + "„Grüße“\",\"size\":\"xlarge\",\"align\":\"center\"}"),
                        w(AgendaWidget.ID, 0, 3, 6, 8, "{\"daysAhead\":5,\"showLocation\":true}"),
                        w(TodoListWidget.ID, 6, 3, 6, 8, "{}"),
                        w(MealWeekWidget.ID, 0, 11, 12, 5, "{}"))));
        for (String locale : LOCALES) {
            String lang = locale.substring(0, 2);
            shots.add(edge("Empty data", "edge-empty-" + lang, locale, LATE_MORNING, Data.EMPTY,
                    "Nothing set up or nothing due: no calendar, empty meal plan, no to-dos, no message (fallback "
                            + "text), transit outside its windows ('next: …'), target without location",
                    List.of(
                            w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                            w(AgendaWidget.ID, 0, 2, 6, 4, "{}"),
                            w(TodoListWidget.ID, 6, 2, 6, 4, "{}"),
                            w(MealWeekWidget.ID, 0, 6, 12, 4, "{}"),
                            w(DeparturesWidget.ID, 0, 10, 6, 3, "{}"),
                            w(CurrentWeatherWidget.ID, 6, 10, 6, 3, "{}"),
                            w(MessageWidget.ID, 0, 13, 12, 3, "{\"empty\":\"fallback\",\"fallbackText\":\""
                                    + (lang.equals("de") ? "Heute keine Nachricht" : "No message today")
                                    + "\",\"border\":true}"))));
            shots.add(edge("Stale data marker", "edge-stale-" + lang, locale, MORNING, Data.STALE,
                    "Weather 5 h old, transit 25 min old, shared calendar failing: each widget marks its data, the "
                            + "footer names the stale sources", morningPortrait()));
            shots.add(edge("Provider error box", "edge-errors-" + lang, locale, MORNING, Data.FAILING,
                    "EFA down with nothing cached, DWD never reached, meal plan and to-do database reads fail: "
                            + "friendly error boxes instead of broken widgets", List.of(
                            w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                            w(DeparturesWidget.ID, 0, 2, 12, 4, "{\"commutes\":[\"1\",\"2\"]}"),
                            w(CurrentWeatherWidget.ID, 0, 6, 6, 3, "{}"),
                            w(ForecastWeatherWidget.ID, 6, 6, 6, 3, "{}"),
                            w(MealWeekWidget.ID, 0, 9, 6, 7, "{}"),
                            w(TodoListWidget.ID, 6, 9, 6, 7, "{}"))));
        }
        shots.add(edge("Household list", "edge-todo-household-de", "de-DE", EVENING, Data.NORMAL,
                "To-do widget filtered to the household only (persons [\"shared\"]) next to Anna's and Ben's lists "
                        + "without the shared items", List.of(
                        w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                        w(TodoListWidget.ID, 0, 2, 12, 5, "{\"persons\":[\"shared\"],\"done\":\"recent\"}"),
                        w(TodoListWidget.ID, 0, 7, 6, 9, "{\"persons\":[\"1\"],\"includeShared\":false,"
                                + "\"done\":\"recent\"}"),
                        w(TodoListWidget.ID, 6, 7, 6, 9, "{\"persons\":[\"2\"],\"includeShared\":false,"
                                + "\"done\":\"recent\"}"))));
        FooterSettings batteryFooter = new FooterSettings(true, Corner.BOTTOM_RIGHT, true);
        shots.add(edge("Battery low", "edge-battery-low-de", "de-DE", MORNING, Data.NORMAL,
                "Battery 7 %, not charging: battery widgets in three sizes and the footer with the level",
                List.of(
                        w(ClockWidget.ID, 0, 0, 9, 3, "{}"),
                        w(BatteryWidget.ID, 9, 0, 3, 1, "{}"),
                        w(BatteryWidget.ID, 9, 1, 3, 2, "{\"showLastSeen\":true}"),
                        w(BatteryWidget.ID, 0, 3, 6, 3, "{\"showLastSeen\":true}"),
                        w(DeparturesWidget.ID, 0, 6, 12, 10, "{}")))
                .withFooter(batteryFooter).withBattery(7, false));
        shots.add(edge("Battery low", "edge-battery-low-charging-en", "en-GB", MORNING, Data.NORMAL,
                "Battery 7 % while charging, footer with the level", List.of(
                        w(ClockWidget.ID, 0, 0, 9, 3, "{}"),
                        w(BatteryWidget.ID, 9, 0, 3, 3, "{\"showLastSeen\":true}"),
                        w(DeparturesWidget.ID, 0, 3, 12, 13, "{}")))
                .withFooter(batteryFooter).withBattery(7, true));
        shots.add(edge("Footer on and off", "edge-footer-off-de", "de-DE", MORNING, Data.NORMAL,
                "Footer off: the grid uses the whole canvas (compare with the morning page)", morningPortrait())
                .withFooter(FooterSettings.OFF));
        shots.add(edge("Footer on and off", "edge-footer-top-left-battery-de", "de-DE", MORNING, Data.NORMAL,
                "Footer in the top left corner with the battery level", morningPortrait())
                .withFooter(new FooterSettings(true, Corner.TOP_LEFT, true)));
        shots.add(edge("Footer on and off", "edge-footer-bottom-left-en", "en-GB", EVENING, Data.NORMAL,
                "Footer bottom left, landscape", eveningLandscape())
                .withFooter(new FooterSettings(true, Corner.BOTTOM_LEFT, false)).withRotation(90));
        for (String locale : LOCALES) {
            String lang = locale.substring(0, 2);
            shots.add(edge("Guest Wi-Fi", "edge-wifi-guests-" + lang, locale, EVENING, Data.NORMAL,
                    "Guest page: welcome message, the guest network as a scannable QR code with its password, and an "
                            + "open network whose name has the escaped characters ; , : \" \\ (stacked layout)",
                    List.of(
                            w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                            w(MessageWidget.ID, 0, 2, 12, 3, fixed(FinalDemo.message(FinalDemo.WELCOME_DE,
                                    FinalDemo.WELCOME_EN, locale))),
                            w(WifiQrWidget.ID, 0, 5, 12, 6, "{\"network\":\"" + WifiDemoData.GUEST
                                    + "\",\"showPassword\":true}"),
                            w(WifiQrWidget.ID, 0, 11, 6, 5, "{\"network\":\"" + WifiDemoData.CAFE + "\"}"),
                            w(CurrentWeatherWidget.ID, 6, 11, 6, 5, "{}"))));
        }
        shots.add(edge("Guest Wi-Fi", "edge-wifi-landscape-de", "de-DE", EVENING, Data.NORMAL,
                "Landscape: QR code left, text right (auto layout of a wide widget); a widget whose network was "
                        + "deleted shows a notice", List.of(
                        w(WifiQrWidget.ID, 0, 0, 8, 6, "{\"network\":\"" + WifiDemoData.GUEST
                                + "\",\"showPassword\":true,\"caption\":\"Willkommen! WLAN für Gäste\"}"),
                        w(ClockWidget.ID, 8, 0, 4, 3, "{}"),
                        w(WifiQrWidget.ID, 8, 3, 4, 3, "{\"network\":\"99\"}")))
                .withRotation(90));
        for (String locale : LOCALES) {
            String lang = locale.substring(0, 2);
            shots.add(edge("Symbols ♥ ★ ☀", "edge-symbols-" + lang, locale, EVENING, Data.NORMAL,
                    "♥ ★ ☀ in a message (vector fallbacks of the messages renderer) and in a plain note",
                    List.of(
                            w(MessageWidget.ID, 0, 0, 12, 7, fixed(FinalDemo.message(FinalDemo.SYMBOLS_DE,
                                    FinalDemo.SYMBOLS_EN, locale))),
                            w(MessageWidget.ID, 0, 7, 6, 4, fixed(FinalDemo.message(FinalDemo.ANNA_DE,
                                    FinalDemo.ANNA_EN, locale))),
                            w(MessageWidget.ID, 6, 7, 6, 4, fixed(FinalDemo.message(FinalDemo.BEN_DE,
                                    FinalDemo.BEN_EN, locale))),
                            w(TextWidget.ID, 0, 11, 12, 2, "{\"text\":\"Notiz: ♥ ★ ☀\",\"size\":\"large\","
                                    + "\"align\":\"center\"}"),
                            w(ClockWidget.ID, 0, 13, 12, 3, "{}"))));
        }
        for (String locale : LOCALES) {
            String lang = locale.substring(0, 2);
            shots.add(edge("Sun and moon", "edge-sunmoon-" + lang, locale, EVENING, Data.NORMAL,
                    "Sun & moon in every arrangement: wide (side by side), tall (stacked), sun only with twilight "
                            + "and solar noon, moon only with moonrise/moonset, large style",
                    List.of(
                            w(SunMoonWidget.ID, 0, 0, 12, 4, "{\"showTwilight\":true,\"showMoonTimes\":true}"),
                            w(SunMoonWidget.ID, 0, 4, 5, 8, "{\"style\":\"large\"}"),
                            w(SunMoonWidget.ID, 5, 4, 7, 4, "{\"showMoon\":false,\"showTwilight\":true,"
                                    + "\"showSolarNoon\":true,\"style\":\"large\"}"),
                            w(SunMoonWidget.ID, 5, 8, 7, 4, "{\"showSun\":false,\"showMoonTimes\":true}"),
                            w(ClockWidget.ID, 0, 12, 12, 4, "{}"))));
        }
    }

    // ------------------------------------------------------------------ waste collection

    private static void wasteShots(List<Shot> shots) {
        for (String locale : LOCALES) {
            String lang = locale.substring(0, 2);
            shots.add(edge("Waste collection", "edge-waste-evening-" + lang, locale, EVENING, Data.NORMAL,
                    "The evening before a pickup (from 15:00): black banner, large and compact; below a list "
                            + "filtered to paper and packaging",
                    List.of(
                            w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                            w(WasteNextWidget.ID, 0, 2, 12, 7, "{}"),
                            w(WasteNextWidget.ID, 0, 9, 12, 1, "{\"style\":\"compact\"}"),
                            w(WasteNextWidget.ID, 0, 10, 6, 6, "{\"types\":[\"paper\",\"packaging\"],"
                                    + "\"highlight\":false,\"daysAhead\":60}"),
                            w(TodoListWidget.ID, 6, 10, 6, 6, "{}"))));
            shots.add(edge("Waste collection", "edge-waste-morning-" + lang, locale, LATE_MORNING, Data.NORMAL,
                    "Late morning, no banner: next pickups, compact line 'Morgen: …'",
                    List.of(
                            w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                            w(WasteNextWidget.ID, 0, 2, 6, 6, "{\"showHeading\":false}"),
                            w(WasteNextWidget.ID, 6, 2, 6, 1, "{\"style\":\"compact\"}"),
                            w(MealWeekWidget.ID, 0, 8, 12, 8, "{}"))));
            shots.add(edge("Waste collection", "edge-waste-morning-banner-" + lang, locale, MORNING,
                    Data.NORMAL.withWaste(FinalDemo.Waste.PICKUP_TODAY),
                    "Pickup day before 09:00: the morning banner in the default 6×3, 4×3, 3×3 and one-row sizes; "
                            + "narrow banners keep the waste types (short names) over the phrase",
                    List.of(
                            w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                            w(WasteNextWidget.ID, 0, 2, 6, 3, "{}"),
                            w(WasteNextWidget.ID, 6, 2, 4, 3, "{}"),
                            w(WasteNextWidget.ID, 0, 5, 3, 3, "{}"),
                            w(WasteNextWidget.ID, 3, 5, 3, 1, "{\"style\":\"compact\"}"),
                            w(WasteNextWidget.ID, 6, 5, 6, 1, "{\"style\":\"compact\"}"),
                            w(WasteNextWidget.ID, 3, 6, 3, 2, "{}"),
                            w(WasteNextWidget.ID, 6, 6, 6, 2, "{}"),
                            w(MealWeekWidget.ID, 0, 8, 12, 8, "{}"))));
            shots.add(edge("Waste collection", "edge-waste-empty-" + lang, locale, LATE_MORNING,
                    Data.NORMAL.withWaste(FinalDemo.Waste.EMPTY),
                    "No pickup in the next 21 days: the text wraps (6×3, 4×3, 3×3) or takes a shorter whole form "
                            + "(3×1, 6×1)",
                    List.of(
                            w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                            w(WasteNextWidget.ID, 0, 2, 6, 3, "{}"),
                            w(WasteNextWidget.ID, 6, 2, 4, 3, "{}"),
                            w(WasteNextWidget.ID, 0, 5, 3, 3, "{}"),
                            w(WasteNextWidget.ID, 3, 5, 3, 1, "{\"style\":\"compact\"}"),
                            w(WasteNextWidget.ID, 6, 5, 6, 1, "{\"style\":\"compact\"}"),
                            w(MealWeekWidget.ID, 0, 8, 12, 8, "{}"))));
            shots.add(edge("Waste collection", "edge-waste-error-" + lang, locale, LATE_MORNING,
                    Data.NORMAL.withWaste(FinalDemo.Waste.UNREACHABLE),
                    "The waste calendar never answered: error box in the default 6×3, 4×3, 3×3 and one-row sizes",
                    List.of(
                            w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                            w(WasteNextWidget.ID, 0, 2, 6, 3, "{}"),
                            w(WasteNextWidget.ID, 6, 2, 4, 3, "{}"),
                            w(WasteNextWidget.ID, 0, 5, 3, 3, "{}"),
                            w(WasteNextWidget.ID, 3, 5, 3, 1, "{\"style\":\"compact\"}"),
                            w(WasteNextWidget.ID, 6, 5, 6, 1, "{\"style\":\"compact\"}"),
                            w(MealWeekWidget.ID, 0, 8, 12, 8, "{}"))));
        }
    }

    private static Shot edge(String group, String name, String locale, Instant clock, Data data, String caption,
            List<WidgetData> widgets) {
        return new Shot(EDGE, group, name, group, caption, locale, 0, clock, FooterSettings.DEFAULT, 71, false, data,
                widgets);
    }

    static String fixed(String messageId) {
        return "{\"mode\":\"fixed\",\"message\":\"" + messageId + "\",\"border\":true}";
    }

    static WidgetData w(String type, int x, int y, int width, int height, String config) {
        return new WidgetData(type + "@" + x + "," + y, type, x, y, width, height, config);
    }

    // ------------------------------------------------------------------ playlist date ranges (2026-12-19)

    /** 26.12.2026, 10:00 in Berlin: a Saturday, so the normal start page's Saturday window matches too. */
    static final Instant VISIT_DAY = java.time.LocalDateTime.of(2026, 12, 26, 10, 0).atZone(FinalDemo.ZONE).toInstant();

    /**
     * The visit page of a family visit: a playlist entry with the date range 26.12.2026 only, exclusive, refreshed
     * every 5 minutes. The picture is chosen by the real playlist rules ({@code Playlist.eligible}) at
     * {@link #VISIT_DAY}: the exclusive visit page wins over the start page whose Saturday window also matches.
     */
    private static void visitDay(List<Shot> shots) {
        java.time.LocalDate day = java.time.LocalDate.of(2026, 12, 26);
        List<dev.inkboard.core.kindle.Playlist.Entry> playlist = List.of(
                new dev.inkboard.core.kindle.Playlist.Entry("start", true, List.of(new dev.inkboard.core.kindle.PageWindow(
                        0, 1440, java.util.EnumSet.of(java.time.DayOfWeek.SATURDAY)))),
                new dev.inkboard.core.kindle.Playlist.Entry("visit", true, List.of(new dev.inkboard.core.kindle.PageWindow(
                        0, 1440, java.util.EnumSet.allOf(java.time.DayOfWeek.class), 5)), day, day, true));
        List<String> shown = dev.inkboard.core.kindle.Playlist.eligible(playlist,
                java.time.LocalDateTime.ofInstant(VISIT_DAY, FinalDemo.ZONE)).pageIds();
        if (!shown.equals(List.of("visit"))) {
            throw new IllegalStateException("the visit day shows " + shown);
        }
        for (String locale : LOCALES) {
            String lang = locale.substring(0, 2);
            boolean de = lang.equals("de");
            shots.add(new Shot(PLAYLIST, "Visit day (date range, exclusive)", "page-visit-portrait-" + lang,
                    "Visit 26.12.", "Playlist entry valid 26.12.2026 only, exclusive (the start page's Saturday "
                            + "window is pushed aside), window 00:00–24:00 every 5 minutes; nothing to change "
                            + "afterwards (the entry shows as expired)", locale, 0, VISIT_DAY, FooterSettings.DEFAULT,
                    71, false, Data.NORMAL, List.of(
                            w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                            w(TextWidget.ID, 0, 3, 12, 4, "{\"text\":\"" + (de ? "★ Herzlich willkommen! ★"
                                    : "★ Welcome! ★") + "\",\"size\":\"xlarge\",\"align\":\"center\"}"),
                            w(TextWidget.ID, 0, 7, 12, 5, "{\"text\":\"" + (de
                                    ? "Schön, dass ihr da seid. Frohe Weihnachten!"
                                    : "So glad you are here. Merry Christmas!")
                                    + "\",\"size\":\"large\",\"align\":\"center\",\"border\":true}"),
                            w(TextWidget.ID, 0, 12, 12, 4, "{\"text\":\"" + (de
                                    ? "WLAN: siehe Karte am Kühlschrank"
                                    : "Wi-Fi: see the card on the fridge")
                                    + "\",\"size\":\"large\",\"align\":\"center\"}"))));
        }
    }
}
