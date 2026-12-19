package dev.inkboard.weather.warnings;

import dev.inkboard.weather.TestFixtures;
import java.time.Instant;
import java.util.List;

/** The warnings fixtures in {@code src/test/resources/dwd/warnings} (see SOURCE.md there). */
public final class WarningFixtures {

    /** Recorded answer of maps.dwd.de for a point in Bergen/TS on 2026-12-19 (four warnings). */
    public static final String BERGEN = "/dwd/warnings/wfs_bergen_2026-12-19.json";
    /** Recorded answer without warnings. */
    public static final String EMPTY = "/dwd/warnings/wfs_empty.json";
    /** Synthetic answer in the same shape: all four levels, a preliminary information, duplicates, overlaps. */
    public static final String DEMO = "/dwd/warnings/wfs_demo_levels.json";
    /** Tuesday 8 December 2026, 13:30 in Berlin: the clock of the demo fixture. */
    public static final Instant DEMO_NOW = Instant.parse("2026-12-08T12:30:00Z");
    public static final Instant DEMO_FETCHED = Instant.parse("2026-12-08T12:20:00Z");
    public static final LocationKey LAUFFEN = new LocationKey(49.07, 9.15);

    private WarningFixtures() {
    }

    public static byte[] bytes(String resource) {
        return TestFixtures.bytes(resource);
    }

    public static List<Warning> parse(String resource) {
        try {
            return WarningsParser.parse(bytes(resource));
        } catch (WarningsParseException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The demo fixture as the cache holds it (deduplicated), fetched 10 minutes before {@link #DEMO_NOW}. */
    public static WarningSet demoSet() {
        return new WarningSet(DEMO_FETCHED, WarningMerger.merge(parse(DEMO)));
    }

    public static Warning warning(String id, String event, int level, String onset, String expires) {
        return new Warning(id, null, event, WarningGroup.of(null, event), WarningKind.WARNING, level,
                "Amtliche WARNUNG vor " + event, "", "", Instant.parse("2026-12-08T06:00:00Z"), Instant.parse(onset),
                expires == null ? null : Instant.parse(expires), "Lauffen am Neckar", 808125056L);
    }
}
