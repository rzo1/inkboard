package dev.inkboard.weather.warnings;

import java.time.Instant;
import java.util.Objects;

/**
 * One DWD weather warning for a location, normalized from the WFS layer {@code dwd:Warnungen_Gemeinden}. Texts are
 * cleaned and length-limited by the parser ({@link WarningsParser}); they are German, as DWD publishes them.
 *
 * @param id          DWD's CAP identifier
 * @param eventCode   DWD's event code {@code EC_II} (e.g. {@code "52"}), may be {@code null}
 * @param event       DWD's event text in capitals, e.g. {@code "STURMBÖEN"}
 * @param group       hazard for the icon
 * @param kind        warning, preliminary information, heat or UV
 * @param level       1 Wetterwarnung (Minor), 2 markante Wetterwarnung (Moderate), 3 Unwetterwarnung (Severe),
 *                    4 extreme Unwetterwarnung (Extreme)
 * @param headline    e.g. "Amtliche WARNUNG vor STURMBÖEN", may be empty
 * @param description e.g. "Es treten Sturmböen ... auf.", may be empty
 * @param instruction DWD's advice, may be empty
 * @param sent        when DWD issued this version
 * @param onset       start of the warned period
 * @param expires     end of the warned period, {@code null} if open
 * @param areaName    the municipality (warn cell) name, e.g. "Lauffen am Neckar", may be empty
 * @param warnCellId  DWD's warn cell id, may be {@code null}
 */
public record Warning(String id, String eventCode, String event, WarningGroup group, WarningKind kind, int level,
        String headline, String description, String instruction, Instant sent, Instant onset, Instant expires,
        String areaName, Long warnCellId) {

    public Warning {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(sent, "sent");
        Objects.requireNonNull(onset, "onset");
        headline = headline == null ? "" : headline;
        description = description == null ? "" : description;
        instruction = instruction == null ? "" : instruction;
        areaName = areaName == null ? "" : areaName;
        if (level < 1 || level > 4) {
            throw new IllegalArgumentException("level must be 1..4: " + level);
        }
    }

    /**
     * The level used for order, filter and display: the CAP level, but at least 3 for a preliminary information
     * (Vorabinformation Unwetter, DWD "Stufe ab 3"; CAP says Minor although it announces an Unwetter).
     */
    public int rank() {
        return kind == WarningKind.PRELIMINARY ? Math.max(3, level) : level;
    }

    /** Over: the end lies at or before {@code now}. */
    public boolean isExpired(Instant now) {
        return expires != null && !expires.isAfter(now);
    }

    /** In force at {@code now} (started and not over). */
    public boolean isActive(Instant now) {
        return !onset.isAfter(now) && !isExpired(now);
    }

    public Warning withPeriod(Instant newOnset, Instant newExpires) {
        return new Warning(id, eventCode, event, group, kind, level, headline, description, instruction, sent, newOnset,
                newExpires, areaName, warnCellId);
    }
}
