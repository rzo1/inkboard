package dev.inkboard.weather.forecast;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleUnaryOperator;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Streaming (StAX) parser for single-station MOSMIX_L KML files.
 *
 * <p>Structure (namespaces {@code kml:} = {@value #KML_NS}, {@code dwd:} = {@value #DWD_NS}):
 * <pre>
 * kml:kml/kml:Document
 *   kml:ExtendedData/dwd:ProductDefinition
 *     dwd:IssueTime                       2026-12-06T09:00:00.000Z
 *     dwd:ForecastTimeSteps/dwd:TimeStep* 2026-12-06T10:00:00.000Z ...
 *   kml:Placemark
 *     kml:name                            station id
 *     kml:description                     station name
 *     kml:ExtendedData/dwd:Forecast[@dwd:elementName]/dwd:value   whitespace separated, "-" = missing
 *     kml:Point/kml:coordinates           lon,lat,elevation
 * </pre>
 *
 * <p>Robustness: elements that are absent stay {@code null}; {@code -}, unparseable or non-finite numbers and
 * values outside the plausible range of the element ({@link #PLAUSIBLE}; ww must be an integer code) are
 * {@code null}; value lists shorter than the time steps are padded with {@code null}, longer ones are cut.
 * A file that is not well-formed (for example truncated before the end of the placemark), has no issue time,
 * no time steps or no placemark fails with {@link MosmixParseException}. DTDs and external entities are
 * disabled.
 */
public final class MosmixKmlParser {

    public static final String KML_NS = "http://www.opengis.net/kml/2.2";
    public static final String DWD_NS = "https://opendata.dwd.de/weather/lib/pointforecast_dwd_extension_V1_0.xsd";

    /** The MOSMIX elements read into {@link ForecastStep}; all others are skipped without parsing. */
    public static final Set<String> ELEMENTS = Set.of("TTT", "Td", "FF", "FX1", "DD", "N", "Neff", "ww", "RR1c",
            "RRS1c", "SunD1", "wwP", "R101", "PPPP");

    /** MOSMIX_L has 247 hourly steps; anything far beyond that is not a MOSMIX file. */
    static final int MAX_STEPS = 2000;

    private MosmixKmlParser() {
    }

    public static MosmixDocument parse(byte[] kml) throws MosmixParseException {
        return parse(new ByteArrayInputStream(kml));
    }

    /** Parses a KML stream (the encoding is taken from the XML declaration, DWD uses ISO-8859-1). */
    public static MosmixDocument parse(InputStream kml) throws MosmixParseException {
        XMLStreamReader r = null;
        try {
            r = factory().createXMLStreamReader(kml);
            return read(r);
        } catch (XMLStreamException e) {
            throw new MosmixParseException("Malformed or truncated MOSMIX KML: " + e.getMessage(), e);
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (XMLStreamException ignored) {
                    // nothing to do
                }
            }
        }
    }

    private static XMLInputFactory factory() {
        XMLInputFactory f = XMLInputFactory.newDefaultFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        return f;
    }

    private static MosmixDocument read(XMLStreamReader r) throws XMLStreamException, MosmixParseException {
        Instant issueTime = null;
        List<Instant> times = new ArrayList<>();
        Map<String, Double[]> values = new HashMap<>();
        String stationId = null;
        String stationName = null;
        double[] coordinates = null;
        boolean inPlacemark = false;
        boolean placemarkDone = false;
        String element = null;

        loop:
        while (r.hasNext()) {
            int event = r.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                String ns = r.getNamespaceURI();
                String local = r.getLocalName();
                if (isDwd(ns)) {
                    switch (local) {
                        case "IssueTime" -> issueTime = instant(r.getElementText(), "IssueTime");
                        case "TimeStep" -> {
                            if (times.size() >= MAX_STEPS) {
                                throw new MosmixParseException("More than " + MAX_STEPS + " time steps");
                            }
                            times.add(instant(r.getElementText(), "TimeStep"));
                        }
                        case "Forecast" -> element = inPlacemark ? elementName(r) : null;
                        case "value" -> {
                            if (element != null && ELEMENTS.contains(element)) {
                                values.putIfAbsent(element, numbers(r.getElementText()));
                            }
                        }
                        default -> {
                            // other DWD metadata (ProductID, ReferencedModel, ...) is not needed
                        }
                    }
                } else if (isKml(ns)) {
                    switch (local) {
                        case "Placemark" -> inPlacemark = true;
                        case "name" -> {
                            if (inPlacemark) {
                                stationId = r.getElementText().strip();
                            }
                        }
                        case "description" -> {
                            if (inPlacemark) {
                                stationName = r.getElementText().strip();
                            }
                        }
                        case "coordinates" -> {
                            if (inPlacemark) {
                                coordinates = coordinates(r.getElementText());
                            }
                        }
                        default -> {
                            // structure elements
                        }
                    }
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                if (isKml(r.getNamespaceURI()) && "Placemark".equals(r.getLocalName()) && inPlacemark) {
                    // single-station file: everything needed has been read
                    placemarkDone = true;
                    break loop;
                }
                if (isDwd(r.getNamespaceURI()) && "Forecast".equals(r.getLocalName())) {
                    element = null;
                }
            }
        }

        if (issueTime == null) {
            throw new MosmixParseException("No dwd:IssueTime found");
        }
        if (times.isEmpty()) {
            throw new MosmixParseException("No dwd:ForecastTimeSteps found");
        }
        if (!placemarkDone || stationId == null || stationId.isEmpty()) {
            throw new MosmixParseException("No complete kml:Placemark with a station id found");
        }

        int mismatches = 0;
        for (Double[] v : values.values()) {
            if (v.length != times.size()) {
                mismatches++;
            }
        }
        List<ForecastStep> steps = new ArrayList<>(times.size());
        for (int i = 0; i < times.size(); i++) {
            steps.add(step(times.get(i), values, i));
        }
        return new MosmixDocument(stationId, stationName,
                coordinates == null ? null : coordinates[1],
                coordinates == null ? null : coordinates[0],
                coordinates == null || coordinates.length < 3 || Double.isNaN(coordinates[2]) ? null : coordinates[2],
                issueTime, steps, values.keySet(), mismatches);
    }

    private static ForecastStep step(Instant time, Map<String, Double[]> values, int i) {
        return ForecastStep.builder(time)
                .temperatureC(convert(values, "TTT", i, Units::kelvinToCelsius))
                .dewPointC(convert(values, "Td", i, Units::kelvinToCelsius))
                .windSpeedKmh(convert(values, "FF", i, Units::msToKmh))
                .windGustKmh(convert(values, "FX1", i, Units::msToKmh))
                .windDirectionDeg(convert(values, "DD", i, d -> d))
                .cloudCoverPct(convert(values, "N", i, d -> d))
                .effectiveCloudCoverPct(convert(values, "Neff", i, d -> d))
                .weatherCode(code(value(values, "ww", i)))
                .precipitationMm(convert(values, "RR1c", i, Units::kgPerSquareMetreToMm))
                .snowRainEquivalentMm(convert(values, "RRS1c", i, Units::kgPerSquareMetreToMm))
                .sunshineSeconds(convert(values, "SunD1", i, d -> d))
                .precipitationProbabilityPct(convert(values, "R101", i, d -> d))
                .precipitationOccurrencePct(convert(values, "wwP", i, d -> d))
                .pressureHpa(convert(values, "PPPP", i, Units::paToHpa))
                .build();
    }

    /**
     * Plausible ranges in the raw MOSMIX units; values outside are treated as missing rather than shown.
     * Generous on purpose: they only catch garbage, not rare weather.
     */
    static final Map<String, double[]> PLAUSIBLE = Map.ofEntries(
            Map.entry("TTT", new double[] {173.15, 343.15}),   // -100 .. +70 °C
            Map.entry("Td", new double[] {173.15, 343.15}),
            Map.entry("FF", new double[] {0, 150}),            // m/s
            Map.entry("FX1", new double[] {0, 150}),
            Map.entry("DD", new double[] {0, 360}),
            Map.entry("N", new double[] {0, 100}),
            Map.entry("Neff", new double[] {0, 100}),
            Map.entry("wwP", new double[] {0, 100}),
            Map.entry("R101", new double[] {0, 100}),
            Map.entry("ww", new double[] {0, 99}),
            Map.entry("RR1c", new double[] {0, 500}),          // kg/m² = mm per hour
            Map.entry("RRS1c", new double[] {0, 500}),
            Map.entry("SunD1", new double[] {0, 3600}),        // s per hour
            Map.entry("PPPP", new double[] {80_000, 110_000})); // Pa

    private static Double value(Map<String, Double[]> values, String element, int i) {
        Double[] v = values.get(element);
        Double raw = v == null || i >= v.length ? null : v[i];
        if (raw == null) {
            return null;
        }
        double[] range = PLAUSIBLE.get(element);
        return range == null || (raw >= range[0] && raw <= range[1]) ? raw : null;
    }

    private static Double convert(Map<String, Double[]> values, String element, int i, DoubleUnaryOperator op) {
        Double raw = value(values, element, i);
        return raw == null ? null : Units.round2(op.applyAsDouble(raw));
    }

    /** ww is a WMO code: an integer 0-99 (written as "61.00"); anything else is missing. */
    private static Integer code(Double raw) {
        if (raw == null || raw < 0 || raw > 99 || Math.abs(raw - Math.rint(raw)) > 1e-6) {
            return null;
        }
        return (int) Math.rint(raw);
    }

    /** Splits a value list; {@code -} and anything that is not a finite number become {@code null}. */
    static Double[] numbers(String text) {
        String s = text.strip();
        if (s.isEmpty()) {
            return new Double[0];
        }
        String[] tokens = s.split("\\s+");
        Double[] out = new Double[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            out[i] = number(tokens[i]);
        }
        return out;
    }

    private static Double number(String token) {
        if (token.equals("-")) {
            return null;
        }
        try {
            double d = Double.parseDouble(token);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static double[] coordinates(String text) {
        String[] parts = text.strip().split("\\s*,\\s*");
        if (parts.length < 2) {
            return null;
        }
        Double lon = number(parts[0]);
        Double lat = number(parts[1]);
        if (lon == null || lat == null) {
            return null;
        }
        Double ele = parts.length > 2 ? number(parts[2]) : null;
        return new double[] {lon, lat, ele == null ? Double.NaN : ele};
    }

    private static String elementName(XMLStreamReader r) {
        for (int i = 0; i < r.getAttributeCount(); i++) {
            if ("elementName".equals(r.getAttributeLocalName(i))) {
                return r.getAttributeValue(i).strip();
            }
        }
        return null;
    }

    private static Instant instant(String text, String what) throws MosmixParseException {
        try {
            return Instant.parse(text.strip());
        } catch (DateTimeParseException e) {
            throw new MosmixParseException("Invalid " + what + ": '" + text.strip() + "'", e);
        }
    }

    private static boolean isDwd(String ns) {
        return ns != null && (ns.equals(DWD_NS) || ns.contains("pointforecast_dwd_extension"));
    }

    private static boolean isKml(String ns) {
        return ns != null && (ns.equals(KML_NS) || ns.startsWith("http://www.opengis.net/kml/"));
    }
}
