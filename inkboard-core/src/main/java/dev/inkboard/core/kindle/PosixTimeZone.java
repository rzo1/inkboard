package dev.inkboard.core.kindle;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The POSIX TZ rule of a zone for {@code X-Inkboard-Tz-Posix} (the Kindle has no zoneinfo files;
 * its wake-up wrapper needs the rule for the DST fall-back fix), e.g. {@code CET-1CEST,M3.5.0,M10.5.0/3}
 * for Europe/Berlin. Pure logic.
 *
 * <p>Built from the zone's two transitions of the current year (into and out of DST) as
 * {@code Mm.w.d[/time]} rules, the time being the local time before the transition (omitted when it
 * is 02:00). A zone without DST now, with ongoing DST rules missing (no future transitions) or with
 * an irregular year gets a fixed offset ({@code std offset} only). Abbreviations that are not 3..6
 * letters are written in the quoted form {@code <+0530>}.
 */
public final class PosixTimeZone {

    private static final Pattern NAME = Pattern.compile("[A-Za-z]{3,6}");
    private static final DateTimeFormatter SHORT_NAME = DateTimeFormatter.ofPattern("zzz", Locale.ENGLISH);

    private PosixTimeZone() {
    }

    public static String of(ZoneId zone, Instant now) {
        ZoneRules rules = zone.getRules();
        int year = now.atZone(zone).getYear();
        Instant yearStart = LocalDateTime.of(year, 1, 1, 0, 0).atZone(zone).toInstant();
        Instant yearEnd = LocalDateTime.of(year + 1, 1, 1, 0, 0).atZone(zone).toInstant();
        ZoneOffsetTransition first = rules.nextTransition(yearStart.minusSeconds(1));
        ZoneOffsetTransition second = first == null ? null : rules.nextTransition(first.getInstant());
        ZoneOffsetTransition third = second == null ? null : rules.nextTransition(second.getInstant());
        boolean regular = !rules.getTransitionRules().isEmpty() && first != null && second != null
                && second.getInstant().isBefore(yearEnd) && (third == null || !third.getInstant().isBefore(yearEnd))
                && first.isGap() != second.isGap();
        if (!regular) {
            ZoneOffset offset = rules.getOffset(now);
            return name(zone, now, offset) + offset(offset);
        }
        ZoneOffsetTransition start = first.isGap() ? first : second;
        ZoneOffsetTransition end = first.isGap() ? second : first;
        ZoneOffset standard = start.getOffsetBefore();
        ZoneOffset daylight = start.getOffsetAfter();
        StringBuilder rule = new StringBuilder()
                .append(name(zone, start.getInstant().minusSeconds(1), standard)).append(offset(standard))
                .append(name(zone, start.getInstant(), daylight));
        if (daylight.getTotalSeconds() - standard.getTotalSeconds() != 3600) {
            rule.append(offset(daylight));
        }
        return rule.append(',').append(date(start)).append(',').append(date(end)).toString();
    }

    /** {@code Mm.w.d[/time]}: week 5 = the last such weekday of the month. */
    private static String date(ZoneOffsetTransition transition) {
        LocalDateTime local = transition.getDateTimeBefore();
        DayOfWeek day = local.getDayOfWeek();
        boolean last = local.toLocalDate().equals(local.toLocalDate().with(TemporalAdjusters.lastInMonth(day)));
        int week = last ? 5 : (local.getDayOfMonth() - 1) / 7 + 1;
        String rule = "M" + local.getMonthValue() + "." + week + "." + day.getValue() % 7;
        int seconds = local.toLocalTime().toSecondOfDay();
        return seconds == 2 * 3600 ? rule : rule + "/" + clock(seconds);
    }

    /** POSIX offsets are west-positive: UTC+1 is {@code -1}. */
    private static String offset(ZoneOffset offset) {
        int seconds = -offset.getTotalSeconds();
        return (seconds < 0 ? "-" : "") + clock(Math.abs(seconds));
    }

    private static String clock(int seconds) {
        int hours = seconds / 3600;
        int minutes = seconds % 3600 / 60;
        int rest = seconds % 60;
        String text = Integer.toString(hours);
        if (minutes != 0 || rest != 0) {
            text += String.format(Locale.ROOT, ":%02d", minutes);
        }
        if (rest != 0) {
            text += String.format(Locale.ROOT, ":%02d", rest);
        }
        return text;
    }

    private static String name(ZoneId zone, Instant at, ZoneOffset offset) {
        String name = SHORT_NAME.format(ZonedDateTime.ofInstant(at, zone));
        if (NAME.matcher(name).matches()) {
            return name;
        }
        int total = offset.getTotalSeconds();
        int abs = Math.abs(total);
        String quoted = String.format(Locale.ROOT, "%s%02d", total < 0 ? "-" : "+", abs / 3600);
        if (abs % 3600 != 0) {
            quoted += String.format(Locale.ROOT, "%02d", abs % 3600 / 60);
        }
        return "<" + quoted + ">";
    }
}
