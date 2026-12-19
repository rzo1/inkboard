package dev.inkboard.core.target;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * What a device reports about itself with an image request, validated (contract of the Kindle fetch
 * script). Every value is optional; a missing, malformed or out-of-range value is {@code null} and
 * never fails the request; unknown parameters are ignored. The values are only displayed and used
 * for the status, never for anything else.
 *
 * @param battery       {@code battery}: charge in percent, 0..100 ({@code 73} or {@code 73%})
 * @param charging      {@code charging=1|0} (also {@code true|false|yes|no})
 * @param wifi          {@code wifi}: signal quality in percent, 0..100
 * @param firmware      {@code fw=5.16.2.1.1}; at most {@value #MAX_TEXT} characters of
 *                      {@code [A-Za-z0-9 ._()-]}
 * @param model         {@code model=PW3}; same rules as {@code firmware}
 * @param uptimeSeconds {@code uptime}: seconds, 0..10 years
 * @param script        {@code script}: integer version of the fetch script, 0..{@value #MAX_SCRIPT}
 * @param temperature   {@code temp}: device temperature in °C, -40..100
 * @param storageMiB    {@code storage}: free storage in MiB, 0..{@value #MAX_MIB}
 * @param memoryMiB     {@code mem}: free memory in MiB, 0..{@value #MAX_MIB}
 * @param scheduled     {@code sched=1|0}: 1 = the device follows the server's
 *                      {@code X-Inkboard-Schedule}
 * @param lastResult    {@code last}: result of the device's previous fetch, one of
 *                      {@link #LAST_RESULTS}; {@code size} means the image was refused because its
 *                      size did not match what the installed script expects
 */
public record Telemetry(Integer battery, Boolean charging, Integer wifi, String firmware, String model,
        Long uptimeSeconds, Integer script, Integer temperature, Long storageMiB, Long memoryMiB,
        Boolean scheduled, String lastResult) {

    public static final Telemetry NONE = new Telemetry(null, null, null, null, null, null, null, null, null, null,
            null, null);

    /** Allowed values of {@code last}. */
    public static final java.util.Set<String> LAST_RESULTS = java.util.Set.of("ok", "size", "png", "http4xx",
            "http5xx", "net", "timeout");

    static final int MAX_TEXT = 32;
    static final int MAX_SCRIPT = 999_999;
    static final long MAX_MIB = 10_000_000L;
    private static final long MAX_UPTIME = 10L * 366 * 24 * 3600;
    /** No raw value longer than this is looked at. */
    private static final int MAX_RAW = 64;

    private static final Pattern TEXT = Pattern.compile("[A-Za-z0-9 ._()-]{1," + MAX_TEXT + "}");
    private static final Pattern UNSIGNED = Pattern.compile("[0-9]{1,12}");
    private static final Pattern SIGNED = Pattern.compile("-?[0-9]{1,4}");

    /** All parameters by name, e.g. from the query string; unknown names are ignored. */
    public static Telemetry from(Function<String, String> parameter) {
        return new Telemetry(percent(parameter.apply("battery")), parseCharging(parameter.apply("charging")),
                percent(parameter.apply("wifi")), parseText(parameter.apply("fw")),
                parseText(parameter.apply("model")), unsigned(parameter.apply("uptime"), MAX_UPTIME),
                toInt(unsigned(parameter.apply("script"), MAX_SCRIPT)), signed(parameter.apply("temp"), -40, 100),
                unsigned(parameter.apply("storage"), MAX_MIB), unsigned(parameter.apply("mem"), MAX_MIB),
                parseCharging(parameter.apply("sched")), lastResult(parameter.apply("last")));
    }

    public static Telemetry from(Map<String, String> parameters) {
        return from(parameters::get);
    }

    /** The parameters of the first fetch-script version (tests and older callers). */
    public static Telemetry parse(String battery, String charging, String wifi, String firmware, String model,
            String uptime, String script) {
        Map<String, String> parameters = new HashMap<>();
        parameters.put("battery", battery);
        parameters.put("charging", charging);
        parameters.put("wifi", wifi);
        parameters.put("fw", firmware);
        parameters.put("model", model);
        parameters.put("uptime", uptime);
        parameters.put("script", script);
        return from(parameters);
    }

    /** True if no value at all was reported. */
    public boolean isEmpty() {
        return equals(NONE);
    }

    /** A whole number from 0 to 100, optionally followed by a percent sign. */
    static Integer percent(String value) {
        if (value == null || value.length() > MAX_RAW) {
            return null;
        }
        String text = value.strip();
        if (text.endsWith("%")) {
            text = text.substring(0, text.length() - 1).strip();
        }
        if (text.isEmpty() || text.length() > 3 || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        int level = Integer.parseInt(text);
        return level <= 100 ? level : null;
    }

    static Integer parseBattery(String value) {
        return percent(value);
    }

    static Boolean parseCharging(String value) {
        if (value == null || value.length() > MAX_RAW) {
            return null;
        }
        return switch (value.strip()) {
            case "1", "true", "TRUE", "yes" -> Boolean.TRUE;
            case "0", "false", "FALSE", "no" -> Boolean.FALSE;
            default -> null;
        };
    }

    static Long unsigned(String value, long max) {
        if (value == null || value.length() > MAX_RAW) {
            return null;
        }
        String text = value.strip();
        if (!UNSIGNED.matcher(text).matches()) {
            return null;
        }
        long number = Long.parseLong(text);
        return number <= max ? number : null;
    }

    static Long parseUptime(String value) {
        return unsigned(value, MAX_UPTIME);
    }

    static Integer signed(String value, int min, int max) {
        if (value == null || value.length() > MAX_RAW) {
            return null;
        }
        String text = value.strip();
        if (!SIGNED.matcher(text).matches()) {
            return null;
        }
        int number = Integer.parseInt(text);
        return number >= min && number <= max ? number : null;
    }

    private static Integer toInt(Long value) {
        return value == null ? null : value.intValue();
    }

    static String lastResult(String value) {
        if (value == null || value.length() > MAX_RAW) {
            return null;
        }
        String text = value.strip();
        return LAST_RESULTS.contains(text) ? text : null;
    }

    static String parseText(String value) {
        if (value == null || value.length() > MAX_RAW) {
            return null;
        }
        String text = value.strip();
        return TEXT.matcher(text).matches() ? text : null;
    }
}
