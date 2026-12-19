package dev.inkboard.transit.commute;

import dev.inkboard.transit.model.Departure;

import java.time.Duration;
import java.time.Instant;

/**
 * "Leave in X min" for one departure.
 *
 * @param status  how to show the row
 * @param minutes whole minutes until one has to leave home, floored (2 min 59 s → 2; −10 s → −1);
 *                negative when it is too late
 */
public record LeaveInfo(Status status, long minutes) {

    public enum Status {
        /** Reachable: leave in {@code minutes} (0 = leave now). */
        LEAVE_IN,
        /** Still departs in the future, but cannot be reached with the walking time any more. */
        MISSED,
        /** The departure (best known time) is in the past. */
        DEPARTED,
        /** Cancelled and not yet departed; {@code minutes} is computed as if it ran. */
        CANCELLED
    }

    /**
     * leave = departure (real-time if known, else planned) − walking time − now, floored to whole minutes.
     * Order of checks: departed (best known time before {@code now}) → cancelled → missed (leave &lt; 0) → leave in.
     */
    public static LeaveInfo compute(Departure departure, int walkingMinutes, Instant now) {
        Instant departs = departure.effectiveTime();
        long seconds = Duration.between(now, departs.minus(Duration.ofMinutes(walkingMinutes))).toSeconds();
        long minutes = Math.floorDiv(seconds, 60);
        if (departs.isBefore(now)) {
            return new LeaveInfo(Status.DEPARTED, minutes);
        }
        if (departure.cancelled()) {
            return new LeaveInfo(Status.CANCELLED, minutes);
        }
        return new LeaveInfo(minutes < 0 ? Status.MISSED : Status.LEAVE_IN, minutes);
    }
}
