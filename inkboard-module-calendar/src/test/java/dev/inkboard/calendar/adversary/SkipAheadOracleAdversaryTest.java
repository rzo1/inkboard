package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import net.fortuna.ical4j.model.Recur;
import org.junit.jupiter.api.Test;

/**
 * Regression guard (passes): the skip-ahead of SECONDLY..WEEKLY series is compared against a naive
 * ical4j expansion from DTSTART for random rules (INTERVAL, BYDAY, BYHOUR, BYMINUTE, BYSETPOS, WKST,
 * COUNT, UTC UNTIL) and DTSTARTs up to six years before the window. Windows that contain a DST
 * transition are avoided, because the oracle does not model gap duplicates.
 */
class SkipAheadOracleAdversaryTest {

    private static final DateTimeFormatter BASIC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final String[] DAYS = {"MO", "TU", "WE", "TH", "FR", "SA", "SU"};

    @Test
    void skipAheadMatchesNaiveExpansion() {
        Random random = new Random(20261206L);
        List<String> mismatches = new ArrayList<>();
        int nonEmpty = 0;
        for (int i = 0; i < 1500; i++) {
            String freq = new String[] {"MINUTELY", "HOURLY", "DAILY", "WEEKLY", "WEEKLY", "DAILY"}[random.nextInt(6)];
            long backMinutes = switch (freq) {
                case "MINUTELY" -> 60L * 24 * 20;
                case "HOURLY" -> 60L * 24 * 400;
                default -> 60L * 24 * 365 * 6;
            };
            int month = new int[] {1, 2, 5, 6, 7, 8, 9, 12}[random.nextInt(8)];
            LocalDate first = LocalDate.of(2026, month, 1 + random.nextInt(25));
            LocalDateTime seed = first.atStartOfDay().minusMinutes((long) (random.nextDouble() * backMinutes)).withSecond(0);
            if (seed.getHour() == 2 || seed.getHour() == 3) {
                seed = seed.withHour(10);
            }
            StringBuilder rule = new StringBuilder("FREQ=" + freq);
            int interval = 1 + random.nextInt(4);
            if (interval > 1) {
                rule.append(";INTERVAL=").append(interval);
            }
            boolean by = false;
            if (random.nextBoolean() && !freq.equals("MINUTELY")) {
                List<String> days = new ArrayList<>(List.of(DAYS));
                Collections.shuffle(days, random);
                rule.append(";BYDAY=").append(String.join(",", days.subList(0, 1 + random.nextInt(4))));
                by = true;
            }
            if (random.nextInt(4) == 0 && freq.equals("DAILY")) {
                rule.append(";BYHOUR=").append(random.nextInt(24)).append(',').append(random.nextInt(24));
                by = true;
            }
            if (random.nextInt(4) == 0 && freq.equals("HOURLY")) {
                rule.append(";BYMINUTE=0,30");
                by = true;
            }
            if (by && random.nextInt(3) == 0) {
                rule.append(";BYSETPOS=").append(random.nextBoolean() ? "1" : "-1");
            }
            if (random.nextInt(3) == 0) {
                rule.append(";WKST=").append(DAYS[random.nextInt(7)]);
            }
            int mode = random.nextInt(3);
            String oracleRule;
            if (mode == 1) {
                rule.append(";COUNT=").append(1 + random.nextInt(5000));
                oracleRule = rule.toString();
            } else if (mode == 2) {
                LocalDateTime untilUtc = first.atStartOfDay()
                        .plusMinutes((long) ((random.nextDouble() - 0.3) * 60 * 24 * 5)).withSecond(0);
                oracleRule = rule + ";UNTIL=" + BASIC.format(
                        untilUtc.atOffset(ZoneOffset.UTC).atZoneSameInstant(BERLIN).toLocalDateTime());
                rule.append(";UNTIL=").append(BASIC.format(untilUtc)).append('Z');
            } else {
                oracleRule = rule.toString();
            }
            ExpansionWindow window = ExpansionWindow.days(first, 1 + random.nextInt(3), BERLIN);
            String ics = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:s\r\nDTSTART;TZID=Europe/Berlin:"
                    + BASIC.format(seed) + "\r\nRRULE:" + rule + "\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";
            CalendarSnapshot snapshot = CalendarExpander.expand("c", ics, window, Instant.EPOCH);
            List<Instant> actual = snapshot.events().stream().map(e -> e.start().toInstant()).toList();

            List<Instant> expected = naive(oracleRule, seed, window);
            if (!expected.isEmpty()) {
                nonEmpty++;
            }
            if (!expected.equals(actual)) {
                mismatches.add("DTSTART=" + seed + " RRULE=" + rule + " window=" + window.firstDay()
                        + " expected " + expected.size() + " got " + actual.size());
            }
        }
        assertThat(nonEmpty).as("the generator must produce enough series with occurrences").isGreaterThan(300);
        assertThat(mismatches).isEmpty();
    }

    /** RFC 5545 semantics without any skipping: DTSTART is the first occurrence, COUNT includes it. */
    private static List<Instant> naive(String rule, LocalDateTime seed, ExpansionWindow window) {
        Recur<LocalDateTime> recur = new Recur<>(rule);
        TreeSet<LocalDateTime> all = new TreeSet<>();
        all.add(seed);
        boolean seedMatches = recur.getDates(seed, seed, seed.plusSeconds(1), 2).contains(seed);
        String effective = rule;
        if (recur.getCount() > 0 && !seedMatches) {
            effective = recur.getCount() == 1 ? null : rule.replaceAll("COUNT=\\d+", "COUNT=" + (recur.getCount() - 1));
        }
        if (effective != null) {
            all.addAll(new Recur<LocalDateTime>(effective).getDates(seed, seed,
                    window.endDay().atStartOfDay().plusDays(1), 5_000_000));
        }
        List<Instant> result = new ArrayList<>();
        for (LocalDateTime local : all) {
            Instant instant = local.atZone(BERLIN).toInstant();
            if (!instant.isBefore(window.from()) && instant.isBefore(window.to())) {
                result.add(instant);
            }
        }
        return result.size() > CalendarExpander.MAX_OCCURRENCES_PER_SERIES
                ? result.subList(0, CalendarExpander.MAX_OCCURRENCES_PER_SERIES)
                : result;
    }
}
