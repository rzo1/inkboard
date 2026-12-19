package dev.inkboard.weather.warnings;

import java.util.Locale;

/**
 * The hazard of a warning, for its icon: from DWD's {@code EC_GROUP} (first entry of a {@code ;}-separated list),
 * else from keywords of the {@code EVENT} text.
 */
public enum WarningGroup {
    THUNDERSTORM, WIND, TORNADO, RAIN, HAIL, SNOW, FOG, FROST, ICE, THAW, HEAT, UV, OTHER;

    /** Pure logic: {@code ecGroup} like {@code "THUNDERSTORM;WIND"}, {@code event} like {@code "STURMBÖEN"}. */
    public static WarningGroup of(String ecGroup, String event) {
        if (ecGroup != null) {
            for (String part : ecGroup.split("[;,]")) {
                WarningGroup group = fromEcGroup(part.strip().toUpperCase(Locale.ROOT));
                if (group != null) {
                    return group;
                }
            }
        }
        return fromEvent(event == null ? "" : event.toUpperCase(Locale.GERMAN));
    }

    private static WarningGroup fromEcGroup(String group) {
        return switch (group) {
            case "THUNDERSTORM" -> THUNDERSTORM;
            case "WIND" -> WIND;
            case "TORNADO" -> TORNADO;
            case "RAIN" -> RAIN;
            case "HAIL" -> HAIL;
            case "SNOWFALL", "SNOWDRIFT" -> SNOW;
            case "FOG" -> FOG;
            case "FROST" -> FROST;
            case "GLAZE", "SLIPPERINESS", "GLAZE_ICE" -> ICE;
            case "THAW" -> THAW;
            case "HEAT" -> HEAT;
            case "UV" -> UV;
            default -> null;
        };
    }

    private static WarningGroup fromEvent(String event) {
        if (event.contains("GEWITTER")) {
            return THUNDERSTORM;
        }
        if (event.contains("TORNADO")) {
            return TORNADO;
        }
        if (event.contains("HAGEL")) {
            return HAIL;
        }
        if (event.contains("BÖEN") || event.contains("WIND") || event.contains("STURM") || event.contains("ORKAN")) {
            return WIND;
        }
        if (event.contains("REGEN")) {
            return RAIN;
        }
        if (event.contains("SCHNEE")) {
            return SNOW;
        }
        if (event.contains("NEBEL")) {
            return FOG;
        }
        if (event.contains("GLÄTTE") || event.contains("GLATTEIS")) {
            return ICE;
        }
        if (event.contains("FROST")) {
            return FROST;
        }
        if (event.contains("TAUWETTER")) {
            return THAW;
        }
        if (event.contains("HITZE")) {
            return HEAT;
        }
        if (event.contains("UV")) {
            return UV;
        }
        return OTHER;
    }
}
