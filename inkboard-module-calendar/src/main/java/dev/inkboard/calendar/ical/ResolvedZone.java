package dev.inkboard.calendar.ical;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.List;
import java.util.Objects;

/**
 * Time zone rules of a TZID. Backed by {@link ZoneRules} instead of {@link ZoneId}, because a
 * zone defined only by a VTIMEZONE component has rules but no registered id.
 *
 * @param id    the TZID as written in the document, or the IANA id
 * @param rules offset rules
 */
record ResolvedZone(String id, ZoneRules rules) {

    static final ResolvedZone UTC = new ResolvedZone("UTC", ZoneOffset.UTC.getRules());

    ResolvedZone {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(rules, "rules");
    }

    static ResolvedZone of(ZoneId zone) {
        return new ResolvedZone(zone.getId(), zone.getRules());
    }

    /**
     * Wall time to instant with {@link java.time.ZonedDateTime#ofLocal} semantics: in a gap the
     * time moves forward by the gap length, in an overlap the earlier offset wins.
     */
    Instant toInstant(LocalDateTime local) {
        List<ZoneOffset> valid = rules.getValidOffsets(local);
        if (valid.size() == 1) {
            return local.toInstant(valid.getFirst());
        }
        if (valid.size() > 1) {
            return local.toInstant(valid.getFirst());
        }
        ZoneOffsetTransition gap = rules.getTransition(local);
        if (gap == null) {
            return local.toInstant(rules.getOffset(Instant.EPOCH));
        }
        return local.plusSeconds(gap.getDuration().getSeconds()).toInstant(gap.getOffsetAfter());
    }

    LocalDateTime toLocal(Instant instant) {
        return LocalDateTime.ofInstant(instant, rules.getOffset(instant));
    }
}
