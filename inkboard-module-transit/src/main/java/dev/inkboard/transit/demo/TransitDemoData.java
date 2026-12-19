package dev.inkboard.transit.demo;

import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.ProductClass;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.TransitProviderException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A real commute as a fixed data set (gallery, widget tests): Lauffen (Neckar) Bahnhof
 * ({@code de:08125:1438}), Anna takes MEX12/MEX18 towards Heilbronn (platform 2), Ben towards Stuttgart/Tübingen
 * (platform 3), bus 664 to Brackenheim from stop point Hp2 for the household. Monday 7 December 2026, 06:32 local.
 * Contains a delay, a cancellation and a platform change. Persons: 1 = Anna, 2 = Ben (as in the other demo data).
 */
public final class TransitDemoData {

    public static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
    public static final LocalDate DAY = LocalDate.of(2026, 12, 7);
    /** Monday 06:32 local: inside all three windows. */
    public static final Instant MORNING = DAY.atTime(6, 32).atZone(ZONE).toInstant();
    /** Monday 10:00 local: outside all windows (compact "next" lines). */
    public static final Instant LATE_MORNING = DAY.atTime(10, 0).atZone(ZONE).toInstant();
    public static final String STOP = "de:08125:1438";

    /** What the provider does in a scenario. */
    public enum Scenario {
        /** Fresh data from 30 s ago. */
        FRESH,
        /** The last fetches failed, the data is 25 min old. */
        STALE,
        /** The provider is down and nothing is cached: error box. */
        DOWN
    }

    private TransitDemoData() {
    }

    public static List<CommuteRecord> commutes() {
        Set<DayOfWeek> workdays = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
        return List.of(
                new CommuteRecord(1, "Anna: Heilbronn", List.of(PersonRef.of(1)), "efa-bw", STOP,
                        "Lauffen (Neckar), Bahnhof", List.of("Heilbronn", "Osterburken"), List.of(),
                        List.of("MEX12", "MEX18"), Set.of(), List.of(), 8, 3, 10, 3, true,
                        List.of(DisplayWindow.ofMinutes(workdays, 6 * 60 + 15, 7 * 60 + 45))),
                new CommuteRecord(2, "Ben: Stuttgart", List.of(PersonRef.of(2)), "efa-bw", STOP,
                        "Lauffen (Neckar), Bahnhof", List.of("Tübingen", "Stuttgart"), List.of(),
                        List.of("MEX12", "MEX18"), Set.of(), List.of(), 8, 3, 10, 3, true,
                        List.of(DisplayWindow.ofMinutes(workdays, 6 * 60 + 30, 8 * 60),
                                DisplayWindow.ofMinutes(workdays, 12 * 60 + 30, 13 * 60 + 30))),
                new CommuteRecord(3, "Bus 664 Brackenheim", List.of(), "efa-bw", STOP,
                        "Lauffen (Neckar), Bahnhof", List.of(), List.of(), List.of("664"), Set.of(ProductClass.BUS),
                        List.of(), 4, 2, 10, 3, true,
                        List.of(DisplayWindow.ofMinutes(workdays, 6 * 60, 7 * 60 + 30))));
    }

    /** The departures of the stop on the demo morning (as the EFA parser would normalize them). */
    public static List<Departure> departures() {
        return departures(DAY);
    }

    /** The departures of the demo morning on another weekday (final gallery: the whole demo week). */
    public static List<Departure> departures(LocalDate day) {
        List<Departure> list = new ArrayList<>();
        list.add(train(day, "MEX12", "06:40", null, true, "3", "3", "Tübingen Hauptbahnhof"));
        list.add(train(day, "MEX18", "06:40", "06:45", false, "3", "3", "Tübingen Hauptbahnhof"));
        list.add(train(day, "MEX12", "06:51", "06:54", false, "2", "2", "Heilbronn Hauptbahnhof"));
        list.add(train(day, "MEX18", "07:07", "07:07", false, "3", "3", "Tübingen Hauptbahnhof"));
        list.add(train(day, "MEX18", "07:16", "07:16", false, "2", "1", "Osterburken, Bahnhof"));
        list.add(train(day, "MEX12", "07:40", "07:40", false, "3", "3", "Tübingen Hauptbahnhof"));
        list.add(train(day, "MEX12", "07:51", null, false, "2", "2", "Heilbronn Hauptbahnhof"));
        list.add(bus(day, "06:37", "06:37"));
        list.add(bus(day, "07:00", "07:02"));
        list.add(bus(day, "07:37", null));
        list.add(new Departure(null, at(day, "06:52"), null, false, false, null, null, "Bus 652", "652",
                ProductClass.BUS, "Bus", "Lauffen (N) Ilsfelder Straße", null, null, STOP + ":0:Hp1", List.of(),
                null, List.of()));
        return list;
    }

    public static DemoTransitSource source(Scenario scenario) {
        return source(scenario, MORNING);
    }

    /**
     * The demo stop as seen at {@code now} (final gallery): the departures of {@code now}'s day, fetched
     * relative to {@code now}.
     */
    public static DemoTransitSource source(Scenario scenario, Instant now) {
        List<Departure> departures = departures(now.atZone(ZONE).toLocalDate());
        Instant fresh = now.minusSeconds(30);
        DepartureSnapshot snapshot = switch (scenario) {
            case FRESH -> new DepartureSnapshot(departures, fresh, Duration.ofSeconds(30), false, null);
            case STALE -> new DepartureSnapshot(departures, now.minus(Duration.ofMinutes(25)),
                    Duration.ofMinutes(25), true, new TransitProviderException(TransitProviderException.Kind.NETWORK,
                            "timeout after 10000 ms calling https://www.efa-bw.de/nvbw/XML_DM_REQUEST"));
            case DOWN -> DepartureSnapshot.error(new TransitProviderException(
                    TransitProviderException.Kind.HTTP_STATUS, "EFA answered HTTP 503"));
        };
        return new DemoTransitSource(commutes(), Map.of(STOP, snapshot), Attributions.EFA_BW);
    }

    private static Departure train(LocalDate day, String line, String planned, String estimated, boolean cancelled,
            String plannedPlatform, String platform, String destination) {
        return new Departure(null, at(day, planned), estimated == null ? null : at(day, estimated), cancelled,
                estimated != null || cancelled, plannedPlatform, platform, "R-Bahn " + line, line,
                ProductClass.REGIONAL_TRAIN, "R-Bahn", destination, null, "SWEG",
                STOP + ":" + platform + ":" + platform, List.of(), null, List.of());
    }

    private static Departure bus(LocalDate day, String planned, String estimated) {
        return new Departure(null, at(day, planned), estimated == null ? null : at(day, estimated), false,
                estimated != null, "Hp2", "Hp2", "Bus 664", "664", ProductClass.BUS, "Bus", "Brackenheim ZOB", null,
                null,
                STOP + ":0:Hp2", List.of(), null, List.of());
    }

    private static Instant at(LocalDate day, String time) {
        return day.atTime(LocalTime.parse(time)).atZone(ZONE).toInstant();
    }
}
