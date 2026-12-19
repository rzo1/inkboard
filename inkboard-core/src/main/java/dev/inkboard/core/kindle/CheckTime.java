package dev.inkboard.core.kindle;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;

/**
 * A local wall time entered in the editor's "what shows when" check, as the instant the playlist is
 * evaluated at (P2, P4). Pure logic.
 *
 * @param instant the instant to evaluate
 * @param gap     the wall time does not exist (DST gap): {@code instant} is the first instant after the gap,
 *                like a window boundary inside the gap
 * @param overlap the wall time occurs twice (repeated hour): {@code instant} is the first occurrence; the
 *                playlist gives the same result for both, because it only looks at the wall time
 */
public record CheckTime(Instant instant, boolean gap, boolean overlap) {

    public static CheckTime ofWall(LocalDateTime wall, ZoneId zone) {
        ZoneOffsetTransition transition = zone.getRules().getTransition(wall);
        if (transition != null && transition.isGap()) {
            return new CheckTime(transition.getInstant(), true, false);
        }
        return new CheckTime(wall.atZone(zone).toInstant(), false, transition != null);
    }
}
