package dev.inkboard.weather.forecast;

import dev.inkboard.weather.dwd.DwdEndpoints;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.io.AtomicFiles;
import dev.inkboard.weather.station.Station;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Stores one {@link CachedForecast} per station as a small UTF-8 text file in a directory (the data
 * directory later), written atomically. Format version 1, tab separated:
 * <pre>
 * inkboard-mosmix-forecast	1
 * station	Q246	NECKARWESTHEIM KKW	49.0333	9.1667	180
 * issued	2026-12-06T09:00:00Z
 * fetched	2026-12-06T10:20:00Z
 * etag	"6b1535a8-4697"
 * last-modified	Sun, 06 Dec 2026 10:15:04 GMT
 * columns	time	temperatureC	dewPointC	...
 * 2026-12-06T10:00:00Z	-1.8	-4.4	...
 * end	247
 * </pre>
 * An empty field is {@code null}. Steps are read by column name, so columns can be added later; unknown
 * columns are ignored, missing ones are {@code null}. Tabs, line breaks and backslashes in strings are
 * escaped. Doubles are written with {@link Double#toString(double)} and therefore round-trip exactly.
 */
public final class ForecastStore {

    static final String MAGIC = "inkboard-mosmix-forecast";
    static final int VERSION = 1;
    /** Last line, {@code end<TAB><number of steps>}: detects files cut off for whatever reason. */
    static final String END = "end";

    private static final System.Logger LOG = System.getLogger(ForecastStore.class.getName());

    private static final List<Column> COLUMNS = List.of(
            dbl("temperatureC", ForecastStep::temperatureC, ForecastStep.Builder::temperatureC),
            dbl("dewPointC", ForecastStep::dewPointC, ForecastStep.Builder::dewPointC),
            dbl("windSpeedKmh", ForecastStep::windSpeedKmh, ForecastStep.Builder::windSpeedKmh),
            dbl("windGustKmh", ForecastStep::windGustKmh, ForecastStep.Builder::windGustKmh),
            dbl("windDirectionDeg", ForecastStep::windDirectionDeg, ForecastStep.Builder::windDirectionDeg),
            dbl("cloudCoverPct", ForecastStep::cloudCoverPct, ForecastStep.Builder::cloudCoverPct),
            dbl("effectiveCloudCoverPct", ForecastStep::effectiveCloudCoverPct,
                    ForecastStep.Builder::effectiveCloudCoverPct),
            new Column("weatherCode", s -> s.weatherCode() == null ? "" : s.weatherCode().toString(),
                    (b, v) -> b.weatherCode(v.isEmpty() ? null : Integer.valueOf(v))),
            dbl("precipitationMm", ForecastStep::precipitationMm, ForecastStep.Builder::precipitationMm),
            dbl("snowRainEquivalentMm", ForecastStep::snowRainEquivalentMm, ForecastStep.Builder::snowRainEquivalentMm),
            dbl("sunshineSeconds", ForecastStep::sunshineSeconds, ForecastStep.Builder::sunshineSeconds),
            dbl("precipitationProbabilityPct", ForecastStep::precipitationProbabilityPct,
                    ForecastStep.Builder::precipitationProbabilityPct),
            dbl("precipitationOccurrencePct", ForecastStep::precipitationOccurrencePct,
                    ForecastStep.Builder::precipitationOccurrencePct),
            dbl("pressureHpa", ForecastStep::pressureHpa, ForecastStep.Builder::pressureHpa));

    private final Path directory;

    public ForecastStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    public Path directory() {
        return directory;
    }

    /** File of a station: {@code mosmix-forecast-<ID>.tsv}. */
    public Path fileFor(String stationId) {
        return directory.resolve("mosmix-forecast-" + DwdEndpoints.normalizeStationId(stationId) + ".tsv");
    }

    /** Writes the forecast atomically, replacing an older file of the same station. */
    public void save(CachedForecast cached) throws IOException {
        AtomicFiles.write(fileFor(cached.forecast().station().id()), serialize(cached).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Loads the forecast of a station. A missing file gives empty; an unreadable or corrupt file is logged
     * at WARNING and also gives empty (the next refresh overwrites it).
     */
    public Optional<CachedForecast> load(String stationId) {
        Path file = fileFor(stationId);
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Cannot read cached forecast " + file + ": " + e);
            return Optional.empty();
        }
        try {
            CachedForecast cached = deserialize(text);
            if (!cached.forecast().station().id().equals(DwdEndpoints.normalizeStationId(stationId))) {
                throw new IllegalArgumentException("file contains station " + cached.forecast().station().id());
            }
            return Optional.of(cached);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Ignoring corrupt cached forecast " + file + ": " + e);
            return Optional.empty();
        }
    }

    static String serialize(CachedForecast cached) {
        Forecast f = cached.forecast();
        Station s = f.station();
        StringBuilder sb = new StringBuilder(64 * 1024);
        line(sb, MAGIC, Integer.toString(VERSION));
        line(sb, "station", s.id(), s.name(), Double.toString(s.latitude()), Double.toString(s.longitude()),
                Integer.toString(s.elevationMeters()));
        line(sb, "issued", f.issueTime().toString());
        line(sb, "fetched", f.fetchedAt().toString());
        line(sb, "etag", cached.validators().etag());
        line(sb, "last-modified", cached.validators().lastModified());
        List<String> header = new ArrayList<>();
        header.add("columns");
        header.add("time");
        COLUMNS.forEach(c -> header.add(c.name()));
        line(sb, header.toArray(String[]::new));
        for (ForecastStep step : f.steps()) {
            List<String> fields = new ArrayList<>();
            fields.add(step.time().toString());
            COLUMNS.forEach(c -> fields.add(c.writer().apply(step)));
            line(sb, fields.toArray(String[]::new));
        }
        line(sb, END, Integer.toString(f.steps().size()));
        return sb.toString();
    }

    static CachedForecast deserialize(String text) {
        String[] lines = text.split("\n", -1);
        int i = 0;
        String[] magic = fields(lines[i++]);
        if (magic.length < 2 || !magic[0].equals(MAGIC)) {
            throw new IllegalArgumentException("not a forecast cache file");
        }
        if (Integer.parseInt(magic[1]) != VERSION) {
            throw new IllegalArgumentException("unsupported version " + magic[1]);
        }
        Map<String, String[]> meta = new HashMap<>();
        String[] columns = null;
        while (i < lines.length) {
            String[] f = fields(lines[i++]);
            if (f[0].equals("columns")) {
                columns = f;
                break;
            }
            meta.put(f[0], f);
        }
        if (columns == null) {
            throw new IllegalArgumentException("no columns line");
        }
        String[] st = require(meta, "station", 6);
        Station station = new Station(st[1], st[2], Double.parseDouble(st[3]), Double.parseDouble(st[4]),
                Integer.parseInt(st[5]));
        Instant issued = Instant.parse(require(meta, "issued", 2)[1]);
        Instant fetched = Instant.parse(require(meta, "fetched", 2)[1]);
        CacheValidators validators = new CacheValidators(optional(meta, "etag"), optional(meta, "last-modified"));

        Map<String, Column> byName = new HashMap<>();
        COLUMNS.forEach(c -> byName.put(c.name(), c));
        List<ForecastStep> steps = new ArrayList<>();
        boolean complete = false;
        for (; i < lines.length; i++) {
            if (lines[i].isEmpty()) {
                continue;
            }
            String[] f = fields(lines[i]);
            if (f[0].equals(END)) {
                if (f.length < 2 || Integer.parseInt(f[1]) != steps.size()) {
                    throw new IllegalArgumentException("end marker does not match the number of steps");
                }
                complete = true;
                break;
            }
            if (f.length != columns.length - 1) {
                throw new IllegalArgumentException("line " + (i + 1) + " has " + f.length + " fields, expected "
                        + (columns.length - 1));
            }
            ForecastStep.Builder b = ForecastStep.builder(Instant.parse(f[0]));
            for (int c = 2; c < columns.length; c++) {
                Column column = byName.get(columns[c]);
                if (column != null) {
                    column.reader().accept(b, f[c - 1]);
                }
            }
            steps.add(b.build());
        }
        if (!complete) {
            throw new IllegalArgumentException("file is incomplete (no end marker)");
        }
        return new CachedForecast(new Forecast(station, issued, fetched, steps), validators);
    }

    private static String[] require(Map<String, String[]> meta, String key, int length) {
        String[] f = meta.get(key);
        if (f == null || f.length < length) {
            throw new IllegalArgumentException("missing or short '" + key + "' line");
        }
        return f;
    }

    private static String optional(Map<String, String[]> meta, String key) {
        String[] f = meta.get(key);
        return f == null || f.length < 2 || f[1].isEmpty() ? null : f[1];
    }

    private static void line(StringBuilder sb, String... fields) {
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) {
                sb.append('\t');
            }
            sb.append(escape(fields[i]));
        }
        sb.append('\n');
    }

    private static String[] fields(String line) {
        String[] raw = line.split("\t", -1);
        for (int i = 0; i < raw.length; i++) {
            raw[i] = unescape(raw[i]);
        }
        return raw;
    }

    static String escape(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\t' -> sb.append("\\t");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    static String unescape(String s) {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(switch (n) {
                    case 't' -> '\t';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    default -> n;
                });
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static Column dbl(String name, Function<ForecastStep, Double> getter,
            BiConsumer<ForecastStep.Builder, Double> setter) {
        return new Column(name, s -> {
            Double v = getter.apply(s);
            return v == null ? "" : Double.toString(v);
        }, (b, v) -> setter.accept(b, v.isEmpty() ? null : Double.valueOf(v)));
    }

    private record Column(String name, Function<ForecastStep, String> writer,
            BiConsumer<ForecastStep.Builder, String> reader) {
    }
}
