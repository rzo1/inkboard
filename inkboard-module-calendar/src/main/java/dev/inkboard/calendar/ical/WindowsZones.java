package dev.inkboard.calendar.ical;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Windows time zone names ("W. Europe Standard Time") to IANA zones. ical4j has no such mapping, so
 * the module ships the CLDR table in {@code windows-zones.txt}.
 */
final class WindowsZones {

    private static final String RESOURCE = "windows-zones.txt";
    private static final Map<String, String> TABLE = load();

    private WindowsZones() {
    }

    /** IANA zone for a Windows name (case-insensitive), if known. */
    static Optional<ZoneId> lookup(String windowsName) {
        if (windowsName == null) {
            return Optional.empty();
        }
        String iana = TABLE.get(windowsName.trim().toLowerCase(Locale.ROOT));
        return iana == null ? Optional.empty() : Optional.of(ZoneId.of(iana));
    }

    /** The table, Windows name (lower case) to IANA id. */
    static Map<String, String> table() {
        return TABLE;
    }

    private static Map<String, String> load() {
        Map<String, String> table = new HashMap<>();
        try (InputStream in = WindowsZones.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + RESOURCE);
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.strip();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                int eq = trimmed.lastIndexOf('=');
                if (eq > 0) {
                    table.put(trimmed.substring(0, eq).strip().toLowerCase(Locale.ROOT), trimmed.substring(eq + 1).strip());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Map.copyOf(table);
    }
}
