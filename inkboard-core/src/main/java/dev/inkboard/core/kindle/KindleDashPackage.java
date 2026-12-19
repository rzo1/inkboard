package dev.inkboard.core.kindle;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The kindle-dash files of one target: the templates of {@code kindle/} (repository root, packaged into
 * inkboard-core as {@code dev/inkboard/core/kindle/dash/}) rendered with the target's values, plus the static
 * files, as single files or as {@code inkboard-kindle.zip}.
 *
 * <p>Pure logic, no CDI. The rendering contract is the one of {@code kindle/README.md} "Template rendering
 * contract" and its reference implementation {@code kindle/test/tool.py render}: every {@code @@NAME@@} sits
 * inside single quotes, the value is inserted with {@code '} replaced by {@code '\''}; values with newline,
 * carriage return or NUL are refused; every value is validated by the same rules as {@code VALIDATORS} of
 * tool.py; unknown keys, unused values and leftover placeholders are errors. {@code KindleDashPackageTest}
 * checks the rules against tool.py itself.
 */
public final class KindleDashPackage {

    /** Directory of the files on the class path. */
    static final String RESOURCE_DIR = "/dev/inkboard/core/kindle/dash/";

    /** Top directory inside the zip ({@code kindle/README.md} "Serving the files"). */
    public static final String ZIP_ROOT = "inkboard-kindle/";

    /** kindle-dash shows its sleeping picture only when the next wake-up is further away than this: one day. */
    public static final int SLEEP_SCREEN_INTERVAL = 86_400;

    /** Fixed modification time of every zip entry, so the same values give the same bytes. */
    private static final FileTime ENTRY_TIME = FileTime.from(Instant.parse("2026-01-01T00:00:00Z"));

    private static final Pattern PLACEHOLDER = Pattern.compile("@@([A-Z0-9_]+)@@");
    private static final Pattern DIGITS = Pattern.compile("[0-9]{1,9}");
    /** Whitespace as Python's {@code str.split()} sees it. */
    private static final String PY_SPACE = "[\\s\\x1c-\\x1f\\x85\\p{Z}]+";
    private static final Map<String, Integer> DOW = Map.of("SUN", 0, "MON", 1, "TUE", 2, "WED", 3, "THU", 4,
            "FRI", 5, "SAT", 6);

    /** {@code server_url} of tool.py: http(s)://host[:port][/path]; a port, if given, is 1-65535. */
    static boolean serverUrl(String v) {
        if (!v.matches("https?://[A-Za-z0-9.:/_~%-]+")) {
            return false;
        }
        String authority = v.substring(v.indexOf("://") + 3);
        int slash = authority.indexOf('/');
        if (slash >= 0) {
            authority = authority.substring(0, slash);
        }
        int colon = authority.indexOf(':');
        if (colon < 0) {
            return true;
        }
        String port = authority.substring(colon + 1);
        return colon > 0 && port.matches("[0-9]{1,5}") && Integer.parseInt(port) >= 1
                && Integer.parseInt(port) <= 65_535;
    }

    /** The rules of {@code VALIDATORS} in {@code kindle/test/tool.py}, key by key. */
    static final Map<String, Predicate<String>> VALIDATORS;

    static {
        Map<String, Predicate<String>> validators = new LinkedHashMap<>();
        validators.put("INKBOARD_SERVER_URL", KindleDashPackage::serverUrl);
        validators.put("INKBOARD_TARGET_ID", v -> v.matches("[A-Za-z0-9_-]+"));
        validators.put("INKBOARD_TOKEN", v -> !v.isEmpty());
        validators.put("INKBOARD_SCRIPT_VERSION", integer(0, 999_999_999));
        validators.put("INKBOARD_WIDTH", integer(1, 20_000));
        validators.put("INKBOARD_HEIGHT", integer(1, 20_000));
        validators.put("INKBOARD_WIFI_TEST_HOST", v -> v.matches("[A-Za-z0-9.:-]{1,253}"));
        validators.put("INKBOARD_TIMEZONE", KindleDashPackage::timezoneName);
        validators.put("INKBOARD_TZ_POSIX", KindleDashPackage::tzPosix);
        validators.put("INKBOARD_FALLBACK_SCHEDULE", KindleDashPackage::cronExpression);
        validators.put("INKBOARD_SCHEDULE", KindleDashPackage::scheduleList);
        validators.put("INKBOARD_SLEEP_SCREEN_INTERVAL", integer(1, 31_536_000));
        VALIDATORS = Map.copyOf(validators);
    }

    /**
     * The values of one target.
     *
     * @param serverUrl        the URL the Kindle reaches Inkboard at, {@code http://host[:port]}, no trailing slash
     * @param token            the target's access token in clear text (never logged)
     * @param width            width of the PNG as the endpoint serves it
     * @param height           height of the PNG as the endpoint serves it
     * @param wifiTestHost     host that {@code wait-for-wifi.sh} pings: the server's host
     * @param fallbackSchedule one baseline cron expression ({@code REFRESH_SCHEDULE})
     * @param schedule         the whole current schedule ({@code X-Inkboard-Schedule})
     */
    public record Values(String serverUrl, String targetId, String token, int scriptVersion, int width, int height,
            String wifiTestHost, String timezone, String tzPosix, String fallbackSchedule, String schedule,
            int sleepScreenInterval) {

        public Values {
            Objects.requireNonNull(serverUrl, "serverUrl");
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(wifiTestHost, "wifiTestHost");
            Objects.requireNonNull(timezone, "timezone");
            Objects.requireNonNull(tzPosix, "tzPosix");
            Objects.requireNonNull(fallbackSchedule, "fallbackSchedule");
            Objects.requireNonNull(schedule, "schedule");
        }

        /** Never prints the token. */
        @Override
        public String toString() {
            return "Values[serverUrl=" + serverUrl + ", targetId=" + targetId + ", token=***, scriptVersion="
                    + scriptVersion + ", width=" + width + ", height=" + height + ", timezone=" + timezone + "]";
        }

        Map<String, String> fetchValues() {
            Map<String, String> values = new LinkedHashMap<>();
            values.put("INKBOARD_SERVER_URL", serverUrl);
            values.put("INKBOARD_TARGET_ID", targetId);
            values.put("INKBOARD_TOKEN", token);
            values.put("INKBOARD_SCRIPT_VERSION", Integer.toString(scriptVersion));
            values.put("INKBOARD_WIDTH", Integer.toString(width));
            values.put("INKBOARD_HEIGHT", Integer.toString(height));
            return values;
        }

        Map<String, String> envValues() {
            Map<String, String> values = new LinkedHashMap<>();
            values.put("INKBOARD_WIFI_TEST_HOST", wifiTestHost);
            values.put("INKBOARD_TIMEZONE", timezone);
            values.put("INKBOARD_TZ_POSIX", tzPosix);
            values.put("INKBOARD_FALLBACK_SCHEDULE", fallbackSchedule);
            values.put("INKBOARD_SCHEDULE", schedule);
            values.put("INKBOARD_SLEEP_SCREEN_INTERVAL", Integer.toString(sleepScreenInterval));
            return values;
        }
    }

    /** A value that the contract refuses; the message names the key, never the value. */
    public static final class InvalidValueException extends IllegalArgumentException {
        private final String key;

        InvalidValueException(String key, String message) {
            super(message);
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    private KindleDashPackage() {
    }

    /** {@code local/fetch-dashboard.sh} of the target (contains the token). */
    public static String fetchScript(Values values) {
        return render(resource("fetch-dashboard.sh.tmpl"), values.fetchValues());
    }

    /** {@code local/env.sh} of the target. */
    public static String envScript(Values values) {
        return render(resource("env.sh.tmpl"), values.envValues());
    }

    /**
     * {@code inkboard-kindle.zip}: {@code install.sh uninstall.sh next-wakeup dash.sh LICENSE.kindle-dash
     * INSTALL.txt local/fetch-dashboard.sh local/env.sh} below {@value #ZIP_ROOT}. Deterministic for the same values.
     */
    public static byte[] zip(Values values) {
        String fetch = fetchScript(values);
        String env = envScript(values);
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("install.sh", resourceBytes("install.sh"));
        files.put("uninstall.sh", resourceBytes("uninstall.sh"));
        files.put("next-wakeup", resourceBytes("next-wakeup"));
        files.put("dash.sh", resourceBytes("dash.sh"));
        files.put("LICENSE.kindle-dash", resourceBytes("LICENSE.kindle-dash"));
        files.put("INSTALL.txt", installText(values).getBytes(StandardCharsets.UTF_8));
        files.put("local/fetch-dashboard.sh", fetch.getBytes(StandardCharsets.UTF_8));
        files.put("local/env.sh", env.getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            ZipEntry dir = new ZipEntry(ZIP_ROOT);
            dir.setLastModifiedTime(ENTRY_TIME);
            zip.putNextEntry(dir);
            zip.closeEntry();
            ZipEntry local = new ZipEntry(ZIP_ROOT + "local/");
            local.setLastModifiedTime(ENTRY_TIME);
            zip.putNextEntry(local);
            zip.closeEntry();
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                ZipEntry entry = new ZipEntry(ZIP_ROOT + file.getKey());
                entry.setLastModifiedTime(ENTRY_TIME);
                zip.putNextEntry(entry);
                zip.write(file.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** Short installation notes inside the zip (no token). */
    static String installText(Values values) {
        return """
                Inkboard kindle-dash package
                ============================

                Target:  %s
                Server:  %s
                Image:   %d x %d px, time zone %s

                local/fetch-dashboard.sh contains the access token of this target. Treat this
                package like a password; regenerating the token in Inkboard revokes it.

                Prerequisites (once): a jailbroken Kindle with KUAL and USBNetwork (SSH), and
                kindle-dash v1.0.0-beta.4 unpacked to /mnt/us/dashboard.
                  Jailbreak:   https://kindlemodding.org/jailbreaking/index.html
                  KUAL, MRPI:  https://kindlemodding.org/jailbreaking/Legacy/post-jailbreak/installing-kual-mrpi/
                  USBNetwork:  https://www.mobileread.com/forums/showthread.php?t=225030
                  kindle-dash: https://github.com/pascalw/kindle-dash/releases/tag/v1.0.0-beta.4

                Install (on the Kindle, via SSH):
                  1. copy the folder inkboard-kindle/ to /mnt/us/
                     (USB drive mode, or: scp -r inkboard-kindle root@kindle:/mnt/us/)
                  2. sh /mnt/us/inkboard-kindle/install.sh /mnt/us/dashboard
                  3. test one fetch:
                     /mnt/us/dashboard/local/fetch-dashboard.sh /tmp/test.png && eips -g /tmp/test.png
                     (Inkboard then shows the target as online with battery, signal, firmware)
                  4. start: /mnt/us/dashboard/stop.sh; /mnt/us/dashboard/start.sh  (or the KUAL entry)
                  5. delete /mnt/us/inkboard-kindle/ again (it contains the token)

                Uninstall: sh /mnt/us/inkboard-kindle/uninstall.sh /mnt/us/dashboard
                Details: kindle/README.md in the Inkboard repository, and the Inkboard README.
                """.formatted(values.targetId(), values.serverUrl(), values.width(), values.height(),
                values.timezone());
    }

    /**
     * Renders a template like {@code tool.py render} (checked mode).
     *
     * @throws InvalidValueException for a refused value, an unknown or unused key, or a placeholder without value
     */
    static String render(String template, Map<String, String> values) {
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('\0') >= 0) {
                throw new InvalidValueException(key, key + ": contains a newline, carriage return or NUL");
            }
            Predicate<String> validator = VALIDATORS.get(key);
            if (validator == null) {
                throw new InvalidValueException(key, "unknown key " + key);
            }
            if (!validator.test(value)) {
                throw new InvalidValueException(key, key + ": invalid value");
            }
        }
        Set<String> used = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder(template.length() + 256);
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = values.get(key);
            if (value == null) {
                throw new InvalidValueException(key, "no value for " + key);
            }
            used.add(key);
            matcher.appendReplacement(out, Matcher.quoteReplacement(value.replace("'", "'\\''")));
        }
        matcher.appendTail(out);
        List<String> unused = new ArrayList<>(values.keySet());
        unused.removeAll(used);
        if (!unused.isEmpty()) {
            throw new InvalidValueException(unused.getFirst(), "unused values " + unused);
        }
        return out.toString();
    }

    // ---- validators (kindle/test/tool.py) --------------------------------------------------------------------

    private static Predicate<String> integer(int lo, int hi) {
        return v -> DIGITS.matcher(v).matches() && Integer.parseInt(v) >= lo && Integer.parseInt(v) <= hi;
    }

    private static Integer value(String v, int lo, int hi, boolean dow) {
        if (dow && DOW.containsKey(v.toUpperCase(Locale.ROOT))) {
            return DOW.get(v.toUpperCase(Locale.ROOT));
        }
        if (!DIGITS.matcher(v).matches()) {
            return null;
        }
        int n = Integer.parseInt(v);
        return n >= lo && n <= hi ? n : null;
    }

    static boolean cronField(String field, int lo, int hi, boolean dow) {
        if (field.isEmpty() || field.startsWith(",") || field.endsWith(",") || field.contains(",,")) {
            return false;
        }
        for (String e : field.split(",", -1)) {
            if (e.equals("*")) {
                continue;
            }
            if (e.startsWith("*/")) {
                String n = e.substring(2);
                if (!DIGITS.matcher(n).matches() || Integer.parseInt(n) < 1 || Integer.parseInt(n) > hi) {
                    return false;
                }
                continue;
            }
            if (e.chars().filter(c -> c == '-').count() > 1 || e.contains("/")) {
                return false;
            }
            if (e.contains("-")) {
                String[] ab = e.split("-", -1);
                Integer a = value(ab[0], lo, hi, dow);
                Integer b = value(ab[1], lo, hi, dow);
                if (a == null || b == null || a > b) {
                    return false;
                }
                continue;
            }
            if (value(e, lo, hi, dow) == null) {
                return false;
            }
        }
        return true;
    }

    /** One 5-field expression of the device dialect (Python's {@code str.split()} on whitespace). */
    static boolean cronExpression(String expression) {
        // Python's str.split(): any run of whitespace (ASCII, the separators 0x1c-0x1f, NEL, Unicode spaces)
        String stripped = expression.replaceAll("^" + PY_SPACE + "|" + PY_SPACE + "$", "");
        String[] fields = stripped.isEmpty() ? new String[0] : stripped.split(PY_SPACE);
        if (fields.length != 5) {
            return false;
        }
        return cronField(fields[0], 0, 59, false) && cronField(fields[1], 0, 23, false)
                && cronField(fields[2], 1, 31, false) && cronField(fields[3], 1, 12, false)
                && cronField(fields[4], 0, 6, true);
    }

    static boolean scheduleList(String s) {
        if (s.isEmpty() || s.length() > 1024 || !s.matches("[0-9A-Za-z*,/; -]+")) {
            return false;
        }
        List<String> parts = new ArrayList<>(List.of(s.split(";", -1)));
        if (!parts.isEmpty() && parts.getLast().isEmpty()) {
            parts.removeLast();
        }
        return !parts.isEmpty() && parts.size() <= 16 && parts.stream().allMatch(KindleDashPackage::cronExpression);
    }

    static boolean timezoneName(String s) {
        return !s.isEmpty() && s.length() <= 64 && s.matches("[A-Za-z0-9_+/-]+") && !s.startsWith("/")
                && !s.endsWith("/") && !s.contains("..") && !s.contains("//");
    }

    static boolean tzPosix(String s) {
        return s.length() >= 4 && s.length() <= 64 && s.matches("[A-Za-z<][A-Za-z0-9<>+,./:-]*")
                && s.chars().anyMatch(c -> c >= '0' && c <= '9');
    }

    // ---- resources ----------------------------------------------------------------------------------------

    static String resource(String name) {
        return new String(resourceBytes(name), StandardCharsets.UTF_8);
    }

    static byte[] resourceBytes(String name) {
        try (InputStream in = KindleDashPackage.class.getResourceAsStream(RESOURCE_DIR + name)) {
            if (in == null) {
                throw new IllegalStateException("kindle-dash file missing on the class path: " + RESOURCE_DIR + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
