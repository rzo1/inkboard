package dev.inkboard.calendar.ical;

import dev.inkboard.calendar.ical.ICalValues.NominalDuration;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.FeedProblem;
import dev.inkboard.calendar.model.PayloadDocument;
import dev.inkboard.calendar.model.RecurrenceInfo;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fortuna.ical4j.model.Recur;

/**
 * Turns fetched iCalendar documents into concrete events for a window: the cache-friendly function
 * {@code (payload, window) -> snapshot}.
 *
 * <p>Covers RRULE (via ical4j {@link Recur}), RDATE, EXDATE, overridden occurrences (RECURRENCE-ID, also with
 * {@code RANGE=THISANDFUTURE}), STATUS:CANCELLED (series incl. their overrides, single occurrences and single events), all-day and multi-day all-day
 * events (exclusive DTEND), DURATION, floating times, TZIDs (IANA, Windows names, vendor prefixes,
 * VTIMEZONE definitions) and DST: series are expanded in their own wall time, so a weekly 09:00
 * meeting in Europe/Berlin stays at 09:00 across the DST change.
 *
 * <p>Never throws for content problems: a document that is no iCalendar at all, a component with a
 * broken DTSTART or RRULE, an unknown time zone, ... become {@link FeedProblem}s; everything else of
 * the feed is still returned. Only a {@code null} argument throws.
 */
public final class CalendarExpander {

    /** SUMMARY and LOCATION are cut to this many code points (with an ellipsis). */
    public static final int MAX_TEXT_LENGTH = 500;

    /** Upper bound of occurrences of one series inside one window (protects against FREQ=SECONDLY). */
    public static final int MAX_OCCURRENCES_PER_SERIES = 500;

    /** Upper bound of occurrences of all series of one payload inside one window (widgets show tens). */
    public static final int MAX_EVENTS_PER_PAYLOAD = 20_000;

    /** Distinct VTIMEZONE definitions used per payload (real feeds have a handful). */
    static final int MAX_VTIMEZONES = 50;

    /** A {@code RANGE=THISANDFUTURE} change that moves the series further is applied to its own occurrence only. */
    static final int MAX_RANGE_SHIFT_DAYS = 366;

    /**
     * Upper bound of dates ical4j computes per series and window, including the safety margin of one
     * day before the window. Larger than {@link #MAX_OCCURRENCES_PER_SERIES} so that the margin cannot
     * use up the budget of the window itself.
     */
    static final int CANDIDATE_LIMIT = 20 * MAX_OCCURRENCES_PER_SERIES;

    private static final Pattern UNTIL_DATE_TIME =
            Pattern.compile("(\\d{8})T(\\d{6})(Z)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNTIL_DATE = Pattern.compile("\\d{8}");
    private static final DateTimeFormatter BASIC_DATE = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT);
    private static final DateTimeFormatter BASIC_DATE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT);

    private CalendarExpander() {
    }

    /** Expands all documents of a payload; fetch metadata is carried over to the snapshot. */
    public static CalendarSnapshot expand(CalendarPayload payload, ExpansionWindow window) {
        ProblemList problems = new ProblemList();
        List<VEventData> events = new ArrayList<>();
        Map<String, RawComponent> vtimezones = new HashMap<>(); // payload-wide: the first definition of a TZID wins
        int[] droppedZones = {0};
        for (PayloadDocument document : payload.documents()) {
            read(document, window, events, problems, vtimezones, droppedZones);
        }
        if (droppedZones[0] > 0) {
            problems.add(new FeedProblem("", "", "Ignored " + droppedZones[0] + " VTIMEZONE definition(s) beyond "
                    + MAX_VTIMEZONES + " distinct TZIDs; events using them get a known zone by name or none"));
        }
        Expansion expansion = new Expansion(payload.calendarId(), window, problems, PayloadBudget.standard());
        List<CalendarEvent> expanded = expansion.run(events);
        // payload-level summaries first and outside the cap, so that they are never the dropped ones
        List<FeedProblem> all = new ArrayList<>(expansion.summary);
        all.addAll(problems.toList());
        return new CalendarSnapshot(payload.calendarId(), payload.etag(), payload.fetchedAt(), window, expanded, all);
    }

    /** Convenience for a single ICS text. */
    public static CalendarSnapshot expand(String calendarId, String ics, ExpansionWindow window, Instant fetchedAt) {
        return expand(new CalendarPayload(calendarId, List.of(new PayloadDocument("", "", ics)), "", fetchedAt),
                window);
    }

    private static void read(PayloadDocument document, ExpansionWindow window, List<VEventData> events,
            List<FeedProblem> problems, Map<String, RawComponent> vtimezones, int[] droppedZones) {
        ICalReader.Result result;
        try {
            result = ICalReader.read(document.ics(), document.source(), problems); // problems go straight in
        } catch (ICalParseException e) {
            problems.add(new FeedProblem(document.source(), "", e.getMessage()));
            return;
        }
        for (RawComponent component : result.components()) {
            if (component.name().equals("VTIMEZONE")) {
                String tzid = component.value("TZID").strip();
                if (vtimezones.containsKey(tzid)) {
                    continue;
                }
                if (vtimezones.size() >= MAX_VTIMEZONES) {
                    droppedZones[0]++;
                } else {
                    vtimezones.put(tzid, component);
                }
            }
        }
        TimeZoneResolver zones = new TimeZoneResolver(vtimezones, window.zone(), document.source(), problems);
        for (RawComponent component : result.components()) {
            if (!component.name().equals("VEVENT")) {
                continue;
            }
            try {
                events.add(toData(component, document.source(), zones, events.size(), problems));
            } catch (IllegalArgumentException e) {
                problems.add(new FeedProblem(document.source(), component.value("UID").strip(),
                        "Skipped event: " + e.getMessage()));
            }
        }
    }

    /**
     * Interprets one VEVENT. Missing or broken DTSTART, RRULE or RECURRENCE-ID skip the event
     * (exception); broken DTEND, DURATION, RDATE or EXDATE values are dropped with a problem entry.
     */
    static VEventData toData(RawComponent event, String source, TimeZoneResolver zones, int order,
            List<FeedProblem> problems) {
        String uid = event.value("UID").strip();
        if (uid.isEmpty()) {
            uid = "generated-" + hash(event.toIcs());
        }
        RawProperty dtstart = event.first("DTSTART");
        if (dtstart == null || dtstart.value().isBlank()) {
            throw new IllegalArgumentException("missing DTSTART");
        }
        ICalTime start = ICalValues.parse(dtstart, zones);

        ICalTime end = null;
        RawProperty dtend = event.first("DTEND");
        if (dtend != null) {
            try {
                end = ICalValues.parse(dtend, zones);
            } catch (IllegalArgumentException e) {
                problems.add(new FeedProblem(source, uid, "Ignored DTEND: " + e.getMessage()));
            }
        }
        NominalDuration duration = null;
        RawProperty durationProperty = event.first("DURATION");
        if (end == null && durationProperty != null) {
            try {
                duration = ICalValues.parseDuration(durationProperty.value());
            } catch (IllegalArgumentException e) {
                problems.add(new FeedProblem(source, uid, "Ignored DURATION: " + e.getMessage()));
            }
        }

        String rrule = null;
        RawProperty rruleProperty = event.first("RRULE");
        if (rruleProperty != null && !rruleProperty.value().isBlank()) {
            String raw = rruleProperty.value().strip().toUpperCase(Locale.ROOT);
            // strict syntax first: ical4j never sees (not even parses) a rule that fails, and only
            // ever gets the canonical form (BY lists without duplicates)
            try {
                rrule = RecurrenceBudget.canonical(raw);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("invalid RRULE '" + ICalValues.shorten(raw) + "' ("
                        + e.getMessage() + ")", e);
            }
            java.util.List<String> extensions = RecurrenceBudget.extensionParts(raw);
            if (!extensions.isEmpty()) {
                problems.add(new FeedProblem(source, uid, "Ignored RRULE extension part(s) "
                        + String.join(", ", extensions)));
            }
            RecurrenceBudget.check(rrule);
            try {
                new Recur<>(rrule);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("invalid RRULE '" + ICalValues.shorten(rrule) + "' ("
                        + e.getMessage() + ")", e);
            }
        }
        if (event.all("RRULE").size() > 1) {
            // RFC 5545 allows one RRULE (RFC 2445 allowed more); the others are never expanded
            problems.add(new FeedProblem(source, uid, "Ignored " + (event.all("RRULE").size() - 1)
                    + " additional RRULE(s); only the first one is used"));
        }
        if (!event.all("EXRULE").isEmpty()) {
            // deprecated in RFC 5545 and never handed to ical4j
            problems.add(new FeedProblem(source, uid, "Ignored EXRULE (deprecated since RFC 5545)"));
        }

        List<ICalValues.RDate> rdates = new ArrayList<>();
        for (RawProperty property : event.all("RDATE")) {
            try {
                rdates.addAll(ICalValues.parseRDates(property, zones));
            } catch (IllegalArgumentException e) {
                problems.add(new FeedProblem(source, uid, "Ignored RDATE: " + e.getMessage()));
            }
        }
        List<ICalTime> exdates = dateList(event, "EXDATE", source, uid, zones, problems);

        ICalTime recurrenceId = null;
        boolean thisAndFuture = false;
        RawProperty rid = event.first("RECURRENCE-ID");
        if (rid != null) {
            recurrenceId = ICalValues.parse(rid, zones);
            String range = rid.param("RANGE");
            thisAndFuture = range != null && range.strip().equalsIgnoreCase("THISANDFUTURE");
        }

        int sequence = 0;
        try {
            sequence = Integer.parseInt(event.value("SEQUENCE").strip());
        } catch (NumberFormatException e) {
            // missing or invalid SEQUENCE counts as 0
        }

        return new VEventData(source, uid,
                ICalValues.singleLineText(event.value("SUMMARY"), MAX_TEXT_LENGTH),
                ICalValues.singleLineText(event.value("LOCATION"), MAX_TEXT_LENGTH),
                event.value("STATUS").strip().equalsIgnoreCase("CANCELLED"),
                start, end, duration, rrule, rdates, exdates, recurrenceId, thisAndFuture, sequence, order);
    }

    private static List<ICalTime> dateList(RawComponent event, String name, String source, String uid,
            TimeZoneResolver zones, List<FeedProblem> problems) {
        List<ICalTime> values = new ArrayList<>();
        for (RawProperty property : event.all(name)) {
            try {
                values.addAll(ICalValues.parseList(property, zones));
            } catch (IllegalArgumentException e) {
                problems.add(new FeedProblem(source, uid, "Ignored " + name + ": " + e.getMessage()));
            }
        }
        return values;
    }

    private static String hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Rewrites UNTIL to the value type of the series, because ical4j compares UNTIL with the
     * candidates in their own type: a UTC UNTIL becomes the wall time in the series' zone, a
     * date-only UNTIL of a timed series becomes the end of that day, a date-time UNTIL of an all-day
     * series becomes its date.
     */
    static String rewriteUntil(String rrule, boolean allDay, ResolvedZone zone) {
        StringBuilder out = new StringBuilder();
        for (String part : rrule.split(";")) {
            if (part.isBlank()) {
                continue;
            }
            String rewritten = part;
            if (part.regionMatches(true, 0, "UNTIL=", 0, 6)) {
                String value = part.substring(6).strip();
                Matcher dateTime = UNTIL_DATE_TIME.matcher(value);
                if (dateTime.matches()) {
                    LocalDateTime local = LocalDateTime.parse(dateTime.group(1) + "T" + dateTime.group(2), BASIC_DATE_TIME);
                    if (dateTime.group(3) != null) {
                        local = zone.toLocal(local.toInstant(java.time.ZoneOffset.UTC));
                    }
                    rewritten = "UNTIL=" + (allDay ? local.toLocalDate().format(BASIC_DATE) : local.format(BASIC_DATE_TIME));
                } else if (UNTIL_DATE.matcher(value).matches() && !allDay) {
                    rewritten = "UNTIL=" + value + "T235959";
                }
            }
            if (!out.isEmpty()) {
                out.append(';');
            }
            out.append(rewritten);
        }
        return out.toString();
    }

    /**
     * Dates of an RRULE in [rangeStart, rangeEnd). RFC 5545 counts DTSTART as the first occurrence
     * of a COUNT-bounded rule even if it does not match the rule; ical4j only counts matches, so
     * COUNT is reduced by one in that case.
     */
    static <T extends Temporal> List<T> ruleDates(String rule, T seed, T rangeStart, T rangeEnd,
            java.time.temporal.TemporalAmount probe, PayloadBudget budget) {
        return ruleDates(rule, seed, rangeStart, rangeEnd, probe, rangeStart, budget);
    }

    /**
     * @param skipTo the seed may be moved forward to (just before) this point; dates before it are
     *               not needed by the caller
     * @param budget charged with the walk's upper bound before ical4j runs
     * @throws IllegalArgumentException if the rule's shape or walk is not accepted (this series only)
     * @throws BudgetExhausted if the payload's budget does not cover this walk
     */
    @SuppressWarnings("unchecked")
    static <T extends Temporal> List<T> ruleDates(String rule, T seed, T rangeStart, T rangeEnd,
            java.time.temporal.TemporalAmount probe, T skipTo, PayloadBudget budget) {
        RecurrenceBudget.check(rule); // the only path into ical4j's expansion; toData checked already
        // the DTSTART probe below: at most 2 periods
        budget.charge(RecurrenceBudget.times(RecurrenceBudget.costPerPeriod(RecurrenceBudget.strictParts(rule)), 2));
        Recur<T> recur = new Recur<>(rule);
        int count = recur.getCount();
        if (count > 0 && !recur.getDates(seed, seed, (T) seed.plus(probe), 2).contains(seed)) {
            if (count == 1) {
                return List.of();
            }
            count--;
            rule = withCount(rule, count);
            recur = new Recur<>(rule);
        }
        // ical4j jumps ahead by itself only without COUNT, and only to one interval before rangeStart;
        // its maxCount counts dates inside [rangeStart, rangeEnd], so the margin before the window
        // (a day: 86,400 dates at FREQ=SECONDLY) would use up maxCount before the window. Move the seed
        // forward by whole periods to just before skipTo: for these frequencies that keeps the grid
        // (and with BYxxx parts every period's set) unchanged.
        ChronoUnit unit = switch (recur.getFrequency()) {
            case SECONDLY -> ChronoUnit.SECONDS;
            case MINUTELY -> ChronoUnit.MINUTES;
            case HOURLY -> ChronoUnit.HOURS;
            case DAILY -> ChronoUnit.DAYS;
            case WEEKLY -> ChronoUnit.WEEKS;
            default -> null; // MONTHLY/YEARLY: month lengths vary, and 20,000 months need no skipping
        };
        if (unit != null && seed.isSupported(unit)) {
            long interval = Math.max(1, recur.getInterval());
            long periods = (unit.between(seed, skipTo) / interval) - 1; // one period of slack
            // with COUNT, skipped periods can only be subtracted when each period has exactly one date
            boolean onePerPeriod = !rule.toUpperCase(Locale.ROOT).contains("BY");
            if (periods > 0 && (count <= 0 || onePerPeriod)) {
                if (count > 0) {
                    if (periods >= count) {
                        return List.of();
                    }
                    rule = withCount(rule, (int) (count - periods));
                    recur = new Recur<>(rule);
                }
                seed = (T) seed.plus(periods * interval, unit);
            }
        }
        budget.charge(RecurrenceBudget.walkWork(rule, seed, rangeStart, rangeEnd));
        return recur.getDates(seed, rangeStart, rangeEnd, CANDIDATE_LIMIT);
    }

    /**
     * Limits shared by all series of one payload: candidate dates ical4j may generate (upper bounds,
     * charged before it runs) and emitted occurrences.
     */
    static final class PayloadBudget {

        private long work;
        private int events;

        PayloadBudget(long work, int events) {
            this.work = work;
            this.events = events;
        }

        static PayloadBudget standard() {
            return new PayloadBudget(RecurrenceBudget.MAX_PAYLOAD_WORK, MAX_EVENTS_PER_PAYLOAD);
        }

        void charge(long amount) {
            if (amount > work) {
                work = 0;
                throw new BudgetExhausted();
            }
            work -= amount;
        }

        /** Takes one emitted occurrence; false once the payload's limit is reached. */
        boolean takeEvent() {
            if (events <= 0) {
                return false;
            }
            events--;
            return true;
        }
    }

    /** The payload's work budget is used up; expansion of further series stops. */
    static final class BudgetExhausted extends RuntimeException {
        BudgetExhausted() {
            super("feed budget exhausted", null, false, false);
        }
    }

    private static String withCount(String rule, int count) {
        return rule.replaceAll("(?i)COUNT=\\d+", "COUNT=" + count);
    }

    /** Expansion of all events of one payload. */
    private static final class Expansion {

        private final String calendarId;
        private final ExpansionWindow window;
        private final List<FeedProblem> problems;
        private final Instant from;
        private final Instant to;
        private final List<CalendarEvent> out = new ArrayList<>();
        private final PayloadBudget budget;
        private boolean eventsCapped;
        /** Payload-level problems (budget used up); at most two entries. */
        final List<FeedProblem> summary = new ArrayList<>();

        Expansion(String calendarId, ExpansionWindow window, List<FeedProblem> problems, PayloadBudget budget) {
            this.calendarId = calendarId;
            this.window = window;
            this.problems = problems;
            this.from = window.from();
            this.to = window.to();
            this.budget = budget;
        }

        /**
         * Groups without RRULE (single events, RDATE-only series, overrides) come first, in file
         * order: they cost nothing and must survive a feed whose series use up the budget. Then the
         * RRULE series, in file order. Deterministic for a given payload.
         */
        List<CalendarEvent> run(List<VEventData> events) {
            Map<String, List<VEventData>> byUid = new LinkedHashMap<>();
            for (VEventData event : events) {
                byUid.computeIfAbsent(event.uid(), k -> new ArrayList<>()).add(event);
            }
            List<List<VEventData>> ordered = new ArrayList<>();
            List<List<VEventData>> withRule = new ArrayList<>();
            for (List<VEventData> group : byUid.values()) {
                (group.stream().anyMatch(e -> e.rrule() != null && e.recurrenceId() == null) ? withRule : ordered)
                        .add(group);
            }
            ordered.addAll(withRule);
            int skippedSeries = 0;
            String skippedSource = "";
            for (List<VEventData> group : ordered) {
                if (budget.work == 0 && group.stream().anyMatch(e -> e.rrule() != null)) {
                    if (skippedSeries++ == 0) {
                        skippedSource = group.getFirst().source();
                    }
                    continue;
                }
                try {
                    expandGroup(group);
                } catch (BudgetExhausted e) {
                    if (skippedSeries++ == 0) {
                        skippedSource = group.getFirst().source();
                    }
                } catch (RuntimeException e) {
                    VEventData first = group.getFirst();
                    problems.add(new FeedProblem(first.source(), first.uid(),
                            "Skipped event: could not expand (" + e.getMessage() + ")"));
                }
            }
            if (skippedSeries > 0) {
                summary.add(new FeedProblem(skippedSource, "", "Feed too large: only partly expanded, "
                        + skippedSeries + " recurring series skipped (expansion budget of "
                        + RecurrenceBudget.MAX_PAYLOAD_WORK + " candidate dates used up)"));
            }
            if (eventsCapped) {
                summary.add(new FeedProblem("", "", "Feed too large: only the first " + MAX_EVENTS_PER_PAYLOAD
                        + " occurrences in the window are used"));
            }
            out.sort(Comparator.comparing((CalendarEvent e) -> e.start().toInstant())
                    .thenComparing(e -> !e.allDay())
                    .thenComparing(CalendarEvent::title, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(CalendarEvent::uid)
                    .thenComparing(e -> e.recurrence().recurrenceId()));
            return out;
        }

        private void expandGroup(List<VEventData> group) {
            VEventData master = null;
            Map<String, VEventData> overrides = new LinkedHashMap<>();
            for (VEventData event : group) {
                if (event.recurrenceId() == null) {
                    if (master == null || event.sequence() > master.sequence()) {
                        master = event;
                    }
                }
            }
            for (VEventData event : group) {
                if (event.recurrenceId() != null) {
                    String key = overrideKey(event.recurrenceId(), master);
                    VEventData existing = overrides.get(key);
                    if (existing == null || event.sequence() > existing.sequence()) {
                        overrides.put(key, event);
                    }
                }
            }
            if (master != null && master.cancelled()) {
                // the whole series is cancelled: its overrides go with it, even those without STATUS:CANCELLED
                // (servers rarely rewrite every override when a series is cancelled; RFC 5545 3.8.1.11 applies
                // the status to the event, which the overrides are instances of)
                return;
            }
            if (master != null) {
                List<Ranged> ranged = rangedOverrides(master, overrides.values());
                if (master.isAllDay()) {
                    expandAllDay(master, overrides.keySet(), ranged);
                } else {
                    expandTimed(master, overrides.keySet(), ranged);
                }
            }
            for (VEventData override : overrides.values()) {
                if (!override.cancelled()) {
                    emitOverride(override, master);
                }
            }
        }

        /**
         * The {@code RANGE=THISANDFUTURE} overrides of a series (RFC 5545 3.8.4.4), sorted by their RECURRENCE-ID:
         * every later occurrence moves by the same amount as the override (in the series' wall time, so DST does
         * not shift it) and takes the override's length, texts and cancellation. A single override of a later
         * occurrence still wins. A change between all-day and timed, or a shift of more than a year, is applied to
         * the occurrence itself only, with a problem entry.
         */
        private List<Ranged> rangedOverrides(VEventData master, java.util.Collection<VEventData> overrides) {
            List<Ranged> ranged = new ArrayList<>();
            for (VEventData override : overrides) {
                if (!override.thisAndFuture() || !master.isRecurring()) {
                    continue;
                }
                if (master.isAllDay() && override.start() instanceof ICalTime.DateValue start) {
                    LocalDate from = dateOf(override.recurrenceId());
                    long days = ChronoUnit.DAYS.between(from, start.date());
                    if (Math.abs(days) <= MAX_RANGE_SHIFT_DAYS) {
                        ranged.add(new Ranged(null, from, Duration.ZERO, days, override));
                        continue;
                    }
                } else if (!master.isAllDay() && master.start() instanceof ICalTime.DateTimeValue masterStart
                        && override.recurrenceId() instanceof ICalTime.DateTimeValue rid
                        && override.start() instanceof ICalTime.DateTimeValue start) {
                    ResolvedZone zone = masterStart.zone();
                    Instant from = seriesInstant(rid, master);
                    Duration shift = Duration.between(zone.toLocal(from), zone.toLocal(start.instant()));
                    if (shift.abs().compareTo(Duration.ofDays(MAX_RANGE_SHIFT_DAYS)) <= 0) {
                        ranged.add(new Ranged(from, null, shift, 0, override));
                        continue;
                    }
                }
                problems.add(new FeedProblem(override.source(), override.uid(), "RECURRENCE-ID;RANGE=THISANDFUTURE "
                        + "that changes between all-day and timed or moves by more than " + MAX_RANGE_SHIFT_DAYS
                        + " days is applied to that occurrence only"));
            }
            ranged.sort(master.isAllDay() ? Comparator.comparing(Ranged::fromDate)
                    : Comparator.comparing(Ranged::fromInstant));
            return ranged;
        }

        /** The last THISANDFUTURE override strictly before a timed occurrence, or null. */
        private static Ranged rangedFor(List<Ranged> ranged, Instant occurrence) {
            Ranged found = null;
            for (Ranged r : ranged) {
                if (r.fromInstant().isBefore(occurrence)) {
                    found = r;
                }
            }
            return found;
        }

        /** The last THISANDFUTURE override strictly before an all-day occurrence, or null. */
        private static Ranged rangedFor(List<Ranged> ranged, LocalDate occurrence) {
            Ranged found = null;
            for (Ranged r : ranged) {
                if (r.fromDate().isBefore(occurrence)) {
                    found = r;
                }
            }
            return found;
        }

        /** Key under which an override replaces a master occurrence. */
        private static String overrideKey(ICalTime recurrenceId, VEventData master) {
            boolean masterAllDay = master != null && master.isAllDay();
            if (recurrenceId instanceof ICalTime.DateValue d) {
                return master != null && !masterAllDay ? "date:" + d.date() : d.date().toString();
            }
            ICalTime.DateTimeValue dt = (ICalTime.DateTimeValue) recurrenceId;
            return masterAllDay ? dt.local().toLocalDate().toString() : seriesInstant(dt, master).toString();
        }

        /**
         * Instant of a value that belongs to a series (EXDATE, RDATE, RECURRENCE-ID). A floating value on
         * a series with its own zone is read in the series' zone, as libical does, not in the window zone.
         */
        private static Instant seriesInstant(ICalTime.DateTimeValue value, VEventData master) {
            if (value.floating() && master != null && master.start() instanceof ICalTime.DateTimeValue start
                    && !start.floating()) {
                return start.zone().toInstant(value.local());
            }
            return value.instant();
        }

        private void expandAllDay(VEventData master, Set<String> overridden, List<Ranged> ranged) {
            LocalDate seed = ((ICalTime.DateValue) master.start()).date();
            long days = allDayLength(master, null);
            long forward = 0;
            long backward = 0;
            for (Ranged r : ranged) {
                forward = Math.max(forward, r.shiftDays() + allDayLength(r.override(), master));
                backward = Math.max(backward, -r.shiftDays());
            }
            LocalDate rangeStart = window.firstDay().minusDays(Math.max(days, forward) + 1);
            LocalDate rangeEnd = window.endDay().plusDays(1 + backward);

            TreeSet<LocalDate> dates = new TreeSet<>();
            if (!seed.isBefore(rangeStart) && seed.isBefore(rangeEnd)) {
                dates.add(seed);
            }
            if (master.rrule() != null) {
                dates.addAll(ruleDates(rewriteUntil(master.rrule(), true, ResolvedZone.of(window.zone())), seed,
                        rangeStart, rangeEnd, java.time.Period.ofDays(1), budget));
            }
            for (ICalValues.RDate rdate : master.rdates()) {
                // explicit and finite: no range filter, the overlap test below decides
                dates.add(dateOf(rdate.start()));
            }
            Set<LocalDate> excluded = new java.util.HashSet<>();
            for (ICalTime exdate : master.exdates()) {
                excluded.add(dateOf(exdate));
            }
            int emitted = 0;
            for (LocalDate date : dates) {
                if (excluded.contains(date) || overridden.contains(date.toString())) {
                    continue;
                }
                Ranged r = rangedFor(ranged, date);
                if (r != null && r.override().cancelled()) {
                    continue;
                }
                VEventData source = r == null ? master : withFallbackTexts(r.override(), master);
                LocalDate start = r == null ? date : date.plusDays(r.shiftDays());
                LocalDate end = start.plusDays(r == null ? days : allDayLength(r.override(), master));
                if (start.isBefore(window.endDay()) && end.isAfter(window.firstDay())) {
                    if (++emitted > MAX_OCCURRENCES_PER_SERIES) {
                        reportCapped(master);
                        return;
                    }
                    RecurrenceInfo info = master.isRecurring()
                            ? new RecurrenceInfo(RecurrenceInfo.Kind.OCCURRENCE, date.toString())
                            : RecurrenceInfo.SINGLE;
                    emitAllDay(source, start, end, info);
                }
            }
            reportIfTruncated(dates.size(), master);
        }

        private void expandTimed(VEventData master, Set<String> overridden, List<Ranged> ranged) {
            ICalTime.DateTimeValue start = (ICalTime.DateTimeValue) master.start();
            ResolvedZone zone = start.zone();
            Span span = timedSpan(master, null);
            // THISANDFUTURE shifts: an occurrence before the window can move into it (forward shift, possibly with
            // a longer span), one after the window too (backward shift)
            Duration forward = Duration.ZERO;
            Duration backward = Duration.ZERO;
            for (Ranged r : ranged) {
                Span other = timedSpan(r.override(), master);
                Duration reach = r.shift().plus(Duration.ofDays(other.days())).plus(other.exact());
                Duration own = Duration.ofDays(span.days()).plus(span.exact());
                if (reach.compareTo(own) > 0 && reach.minus(own).compareTo(forward) > 0) {
                    forward = reach.minus(own);
                }
                if (r.shift().isNegative() && r.shift().abs().compareTo(backward) > 0) {
                    backward = r.shift().abs();
                }
            }
            LocalDateTime rangeStart = zone.toLocal(from).minusDays(span.days() + 1).minus(span.exact()).minus(forward);
            LocalDateTime rangeEnd = zone.toLocal(to).plusDays(1).plus(backward);

            TreeSet<LocalDateTime> locals = new TreeSet<>();
            if (!start.local().isBefore(rangeStart) && start.local().isBefore(rangeEnd)) {
                locals.add(start.local());
            }
            int candidates = 0;
            if (master.rrule() != null) {
                // earliest start that can still overlap the window (one hour for a DST shift), without
                // the day of slack of rangeStart: at FREQ=SECONDLY that day alone is 86,400 candidates
                LocalDateTime earliest = zone.toLocal(from).minusDays(span.days()).minus(span.exact()).minusHours(1)
                        .minus(forward);
                List<LocalDateTime> ruleLocals = ruleDates(rewriteUntil(master.rrule(), false, zone), start.local(),
                        rangeStart, rangeEnd, Duration.ofSeconds(1), earliest, budget);
                candidates = ruleLocals.size();
                locals.addAll(ruleLocals);
            }
            Map<LocalDateTime, Instant> rdateEnds = new HashMap<>();
            for (ICalValues.RDate rdate : master.rdates()) {
                LocalDateTime local = switch (rdate.start()) {
                    case ICalTime.DateValue d -> d.date().atTime(start.local().toLocalTime());
                    case ICalTime.DateTimeValue dt -> zone.toLocal(seriesInstant(dt, master));
                };
                // explicit and finite: no range filter, the overlap test below decides
                locals.add(local);
                Instant periodEnd = periodEnd(rdate, local, zone, master);
                if (periodEnd != null) {
                    rdateEnds.putIfAbsent(local, periodEnd);
                }
            }
            Set<Instant> excludedInstants = new java.util.HashSet<>();
            Set<LocalDate> excludedDates = new java.util.HashSet<>();
            for (ICalTime exdate : master.exdates()) {
                switch (exdate) {
                    case ICalTime.DateValue d -> excludedDates.add(d.date());
                    case ICalTime.DateTimeValue dt -> excludedInstants.add(seriesInstant(dt, master));
                }
            }
            int emitted = 0;
            for (LocalDateTime local : locals) {
                Instant occurrenceStart = zone.toInstant(local);
                if (excludedInstants.contains(occurrenceStart) || excludedDates.contains(local.toLocalDate())
                        || overridden.contains(occurrenceStart.toString())
                        || overridden.contains("date:" + local.toLocalDate())) {
                    continue;
                }
                Ranged r = rangedFor(ranged, occurrenceStart);
                if (r != null && r.override().cancelled()) {
                    continue;
                }
                VEventData source = master;
                Instant shownStart = occurrenceStart;
                Instant occurrenceEnd;
                if (r != null) {
                    source = withFallbackTexts(r.override(), master);
                    LocalDateTime shifted = local.plus(r.shift());
                    shownStart = zone.toInstant(shifted);
                    occurrenceEnd = timedSpan(r.override(), master).endOf(shifted, shownStart, zone);
                } else {
                    Instant rdateEnd = rdateEnds.get(local);
                    occurrenceEnd = rdateEnd != null && !rdateEnd.isBefore(occurrenceStart)
                            ? rdateEnd
                            : span.endOf(local, occurrenceStart, zone);
                }
                if (overlaps(shownStart, occurrenceEnd)) {
                    if (++emitted > MAX_OCCURRENCES_PER_SERIES) {
                        reportCapped(master);
                        return;
                    }
                    RecurrenceInfo info = master.isRecurring()
                            ? new RecurrenceInfo(RecurrenceInfo.Kind.OCCURRENCE, occurrenceStart.toString())
                            : RecurrenceInfo.SINGLE;
                    emitTimed(source, shownStart, occurrenceEnd, info);
                }
            }
            reportIfTruncated(candidates, master);
        }

        /** End of an RDATE PERIOD (RFC 5545 3.8.5.2: the period defines the instance's own end), or null. */
        private static Instant periodEnd(ICalValues.RDate rdate, LocalDateTime local, ResolvedZone zone,
                VEventData master) {
            if (rdate.end() instanceof ICalTime.DateTimeValue end) {
                return seriesInstant(end, master);
            }
            if (rdate.duration() != null && !rdate.duration().isNegative()) {
                NominalDuration d = rdate.duration();
                return zone.toInstant(local.plusDays(d.days())).plus(d.exact());
            }
            return null;
        }

        private void emitOverride(VEventData override, VEventData master) {
            String recurrenceId = switch (override.recurrenceId()) {
                case ICalTime.DateValue d -> d.date().toString();
                case ICalTime.DateTimeValue dt -> master != null && master.isAllDay()
                        ? dt.local().toLocalDate().toString()
                        : seriesInstant(dt, master).toString();
            };
            RecurrenceInfo info = new RecurrenceInfo(RecurrenceInfo.Kind.OVERRIDE, recurrenceId);
            VEventData effective = withFallbackTexts(override, master);
            if (override.start() instanceof ICalTime.DateValue d) {
                long days = allDayLength(override, master);
                LocalDate end = d.date().plusDays(days);
                if (d.date().isBefore(window.endDay()) && end.isAfter(window.firstDay())) {
                    emitAllDay(effective, d.date(), end, info);
                }
                return;
            }
            ICalTime.DateTimeValue start = (ICalTime.DateTimeValue) override.start();
            Span span = timedSpan(override, master);
            Instant s = start.instant();
            Instant e = span.endOf(start.local(), s, start.zone());
            if (overlaps(s, e)) {
                emitTimed(effective, s, e, info);
            }
        }

        private static VEventData withFallbackTexts(VEventData override, VEventData master) {
            if (master == null || (!override.title().isEmpty() && !override.location().isEmpty())) {
                return override;
            }
            return new VEventData(override.source(), override.uid(),
                    override.title().isEmpty() ? master.title() : override.title(),
                    override.location().isEmpty() ? master.location() : override.location(),
                    override.cancelled(), override.start(), override.end(), override.duration(), override.rrule(),
                    override.rdates(), override.exdates(), override.recurrenceId(), override.thisAndFuture(),
                    override.sequence(), override.order());
        }

        private void reportCapped(VEventData master) {
            problems.add(new FeedProblem(master.source(), master.uid(), "Series has more than "
                    + MAX_OCCURRENCES_PER_SERIES + " occurrences in the window; the rest is ignored"));
        }

        /** ical4j stopped at the candidate limit: later occurrences in the window may be missing. */
        private void reportIfTruncated(int candidates, VEventData master) {
            if (candidates >= CANDIDATE_LIMIT) {
                problems.add(new FeedProblem(master.source(), master.uid(), "Series produces more than "
                        + CANDIDATE_LIMIT + " candidate dates around the window; later occurrences are ignored"));
            }
        }

        private boolean overlaps(Instant start, Instant end) {
            if (end.equals(start)) {
                return !start.isBefore(from) && start.isBefore(to);
            }
            return start.isBefore(to) && end.isAfter(from);
        }

        private void emitAllDay(VEventData event, LocalDate start, LocalDate end, RecurrenceInfo info) {
            if (!takeEvent()) {
                return;
            }
            out.add(new CalendarEvent(calendarId, event.uid(), event.title(), event.location(),
                    start.atStartOfDay(window.zone()), end.atStartOfDay(window.zone()), true, info));
        }

        private boolean takeEvent() {
            if (budget.takeEvent()) {
                return true;
            }
            eventsCapped = true;
            return false;
        }

        private void emitTimed(VEventData event, Instant start, Instant end, RecurrenceInfo info) {
            if (!takeEvent()) {
                return;
            }
            out.add(new CalendarEvent(calendarId, event.uid(), event.title(), event.location(),
                    ZonedDateTime.ofInstant(start, window.zone()), ZonedDateTime.ofInstant(end, window.zone()),
                    false, info));
        }

        /** Length in days of an all-day event: DTEND (exclusive), DURATION, else one day. */
        private static long allDayLength(VEventData event, VEventData fallback) {
            LocalDate start = ((ICalTime.DateValue) event.start()).date();
            if (event.end() != null) {
                return Math.max(1, ChronoUnit.DAYS.between(start, dateOf(event.end())));
            }
            if (event.duration() != null) {
                NominalDuration d = event.duration();
                long extra = d.exact().isNegative() || d.exact().isZero() ? 0 : (d.exact().toHours() + 23) / 24;
                return Math.max(1, d.days() + extra);
            }
            if (fallback != null && fallback.isAllDay() && fallback != event) {
                return allDayLength(fallback, null);
            }
            return 1;
        }

        /** Length of a timed event: exact for DTEND, nominal days plus exact time for DURATION. */
        private static Span timedSpan(VEventData event, VEventData fallback) {
            ICalTime.DateTimeValue start = (ICalTime.DateTimeValue) event.start();
            if (event.end() != null) {
                Instant end = switch (event.end()) {
                    case ICalTime.DateValue d -> start.zone().toInstant(d.date().atStartOfDay());
                    case ICalTime.DateTimeValue dt -> dt.instant();
                };
                Duration exact = Duration.between(start.instant(), end);
                return new Span(0, exact.isNegative() ? Duration.ZERO : exact);
            }
            if (event.duration() != null) {
                NominalDuration d = event.duration();
                return d.isNegative() ? new Span(0, Duration.ZERO) : new Span(d.days(), d.exact());
            }
            if (fallback != null && !fallback.isAllDay() && fallback != event) {
                return timedSpan(fallback, null);
            }
            return new Span(0, Duration.ZERO);
        }

        private static LocalDate dateOf(ICalTime value) {
            return switch (value) {
                case ICalTime.DateValue d -> d.date();
                case ICalTime.DateTimeValue dt -> dt.local().toLocalDate();
            };
        }
    }

    /**
     * A {@code RANGE=THISANDFUTURE} override: occurrences after {@code fromInstant} (timed series, shifted by
     * {@code shift} in wall time) or after {@code fromDate} (all-day series, shifted by {@code shiftDays}).
     */
    private record Ranged(Instant fromInstant, LocalDate fromDate, Duration shift, long shiftDays,
            VEventData override) {
    }

    /** Nominal days (wall clock) plus exact time. */
    private record Span(long days, Duration exact) {

        Instant endOf(LocalDateTime localStart, Instant start, ResolvedZone zone) {
            if (days == 0) {
                return start.plus(exact);
            }
            return zone.toInstant(localStart.plusDays(days)).plus(exact);
        }
    }
}
