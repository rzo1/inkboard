package dev.inkboard.weather.station;

import dev.inkboard.weather.dwd.DwdEndpoints;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser for the DWD MOSMIX station catalog ({@code mosmix_stationskatalog.cfg}).
 *
 * <p>Format (checked 2026-12-06), fixed width, ISO-8859-1, two header lines:
 * <pre>
 * ID    ICAO NAME                 LAT    LON     ELEV
 * ----- ---- -------------------- -----  ------- -----
 * 10389 ---- BERLIN-ALEX.          52.31   13.25    37
 *  Q246 ---- NECKARWESTHEIM KKW    49.02    9.10   180
 * </pre>
 * Columns: id (chars 0-4, right aligned), ICAO (5-9, "----" if none), name (11-30). {@code LAT}/{@code LON}
 * are <b>degrees and minutes</b> written as {@code DD.MM} (52.31 = 52&deg;31' = 52.5167&deg;), negative for
 * south/west; elevation in metres. Coordinates and elevation are read as the last three whitespace separated
 * tokens rather than by column, because names of exactly 20 characters touch the latitude column.
 *
 * <p>Lines that do not parse are skipped (and counted); duplicate ids keep the first entry.
 */
public final class StationCatalogParser {

    // name, lat, lon, elevation at the end of the line, after the 11 characters of id + ICAO
    private static final Pattern REST = Pattern.compile("^(.*?)\\s+(-?\\d{1,3}\\.\\d{1,2})\\s+(-?\\d{1,3}\\.\\d{1,2})"
            + "\\s+(-?\\d{1,5})\\s*$");

    private StationCatalogParser() {
    }

    /** Result of parsing: the stations and the number of non-empty data lines that could not be parsed. */
    public record Result(List<Station> stations, int skippedLines) {
        public Result {
            stations = List.copyOf(stations);
        }
    }

    /**
     * Parses raw catalog bytes. The file is ISO-8859-1 today; if the bytes are valid UTF-8 (a possible future
     * change), they are decoded as UTF-8 instead. Pure ASCII is identical in both.
     */
    public static Result parse(byte[] content) {
        return parse(decode(content));
    }

    /** Parses catalog text. */
    public static Result parse(String text) {
        Map<String, Station> byId = new LinkedHashMap<>();
        int skipped = 0;
        for (String line : text.split("\\R")) {
            if (line.isBlank() || isHeader(line)) {
                continue;
            }
            Station station = parseLine(line);
            if (station == null) {
                skipped++;
            } else {
                byId.putIfAbsent(station.id(), station);
            }
        }
        return new Result(new ArrayList<>(byId.values()), skipped);
    }

    static boolean isHeader(String line) {
        String s = line.strip();
        return s.startsWith("ID ") || s.matches("[-\\s]+");
    }

    /** Parses one data line, or returns {@code null} if it is malformed. */
    static Station parseLine(String line) {
        if (line.length() < 12) {
            return null;
        }
        String id = line.substring(0, 5).strip();
        if (!DwdEndpoints.isValidStationId(id)) {
            return null;
        }
        Matcher m = REST.matcher(line.substring(11));
        if (!m.matches()) {
            return null;
        }
        String name = m.group(1).strip();
        try {
            double lat = degreesMinutes(m.group(2));
            double lon = degreesMinutes(m.group(3));
            int elevation = Integer.parseInt(m.group(4));
            return new Station(id, name.isEmpty() ? id : name, lat, lon, elevation);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Converts the catalog's {@code [-]D.MM} notation (degrees, then two digits of arc minutes) to decimal
     * degrees. Example: {@code "52.31"} is 52&deg;31' = 52.516667, {@code "-8.40"} is -8.666667.
     * DWD always writes two minute digits; a single digit is padded on the right ({@code "49.0"} = 49&deg;00').
     * 60 minutes occur (rounding in the source file) and are accepted.
     */
    public static double degreesMinutes(String value) {
        String s = value.strip();
        boolean negative = s.startsWith("-");
        if (negative) {
            s = s.substring(1);
        }
        int dot = s.indexOf('.');
        int degrees = Integer.parseInt(dot < 0 ? s : s.substring(0, dot));
        int minutes = 0;
        if (dot >= 0) {
            String frac = s.substring(dot + 1);
            if (frac.length() == 1) {
                frac = frac + "0";
            }
            minutes = Integer.parseInt(frac);
        }
        if (minutes > 60) {
            throw new IllegalArgumentException("minutes > 60 in '" + value + "'");
        }
        double decimal = degrees + minutes / 60.0;
        return negative ? -decimal : decimal;
    }

    private static String decode(byte[] content) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(content, StandardCharsets.ISO_8859_1);
        }
    }
}
