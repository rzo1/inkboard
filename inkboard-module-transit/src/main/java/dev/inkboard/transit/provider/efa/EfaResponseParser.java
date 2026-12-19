package dev.inkboard.transit.provider.efa;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.GeoPoint;
import dev.inkboard.transit.model.ProductClass;
import dev.inkboard.transit.model.Remark;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.ProviderText;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static dev.inkboard.transit.provider.JsonValues.arr;
import static dev.inkboard.transit.provider.JsonValues.bool;
import static dev.inkboard.transit.provider.JsonValues.decimal;
import static dev.inkboard.transit.provider.JsonValues.integer;
import static dev.inkboard.transit.provider.JsonValues.obj;
import static dev.inkboard.transit.provider.JsonValues.objects;
import static dev.inkboard.transit.provider.JsonValues.str;
import static dev.inkboard.transit.provider.JsonValues.strings;

/**
 * Parser for EFA rapidJSON responses ({@code outputFormat=rapidJSON}) of {@code XML_STOPFINDER_REQUEST} and
 * {@code XML_DM_REQUEST}. Tolerant: missing fields give {@code null}s, stop events without any time are skipped.
 *
 * <p>Error handling: EFA answers errors with HTTP 200 and {@code systemMessages} entries of type {@code error}.
 * Such entries also appear next to valid data (the recorded stop finder answer has error {@code -8011} and 48
 * locations), so they only count when there is no data. An answer without stop events and without
 * {@code locations} means the stop is unknown (recorded live for a non-existing id).
 */
public final class EfaResponseParser {

    private EfaResponseParser() {
    }

    /** Stops from a stop finder response, best match first; addresses, POIs and localities are dropped. */
    public static List<Stop> parseStops(JsonObject root) {
        List<JsonObject> locations = objects(root, "locations");
        if (locations.isEmpty()) {
            String error = errorText(root);
            if (error != null) {
                throw new TransitProviderException(Kind.PROVIDER_ERROR, "EFA stop finder error: " + error);
            }
            return List.of();
        }
        record Candidate(Stop stop, boolean best, int quality, int index) {
        }
        List<Candidate> candidates = new ArrayList<>();
        int index = 0;
        for (JsonObject loc : locations) {
            index++;
            if (!"stop".equals(str(loc, "type"))) {
                continue;
            }
            String id = str(loc, "id");
            String name = str(loc, "name");
            if (id == null || name == null) {
                continue;
            }
            JsonObject parent = obj(loc, "parent");
            String place = str(parent, "name");
            if (place == null) {
                place = str(obj(loc, "properties"), "mainLocality");
            }
            Integer quality = integer(loc, "matchQuality");
            candidates.add(new Candidate(new Stop(id, name, place, coordinates(loc), products(loc)),
                    bool(loc, "isBest"), quality == null ? 0 : quality, index));
        }
        return candidates.stream()
                .sorted(Comparator.comparing(Candidate::best).reversed()
                        .thenComparing(Comparator.comparingInt(Candidate::quality).reversed())
                        .thenComparingInt(Candidate::index))
                .map(Candidate::stop)
                .toList();
    }

    /**
     * Departures of a departure monitor response, in response order (unsorted, unfiltered).
     *
     * @param zone time zone for times without offset
     */
    public static List<Departure> parseDepartures(JsonObject root, ZoneId zone) {
        if (!root.containsKey("version") && !root.containsKey("systemMessages") && !root.containsKey("stopEvents")
                && !root.containsKey("locations")) {
            // JSON, but not EFA rapidJSON at all (proxy or gateway error object): the provider is unusable
            throw new TransitProviderException(Kind.PARSE, "response is not an EFA departure monitor answer", null,
                    true);
        }
        JsonArray events = arr(root, "stopEvents");
        if (events == null || events.isEmpty()) {
            if (objects(root, "locations").isEmpty()) {
                String error = errorText(root);
                if (error != null) {
                    throw new TransitProviderException(Kind.PROVIDER_ERROR, "EFA departure monitor error: " + error);
                }
                throw new TransitProviderException(Kind.UNKNOWN_STOP, "EFA does not know this stop");
            }
            return List.of();
        }
        List<Departure> result = new ArrayList<>(events.size());
        for (JsonObject event : objects(root, "stopEvents")) {
            Departure d = parseStopEvent(event, zone);
            if (d != null) {
                result.add(d);
            }
        }
        return result;
    }

    static Departure parseStopEvent(JsonObject e, ZoneId zone) {
        Instant planned = ProviderText.parseTime(str(e, "departureTimePlanned"), zone);
        if (planned == null) {
            planned = ProviderText.parseTime(str(e, "departureTimeBaseTimetable"), zone);
        }
        Instant estimated = ProviderText.parseTime(str(e, "departureTimeEstimated"), zone);
        if (planned == null) {
            planned = estimated;
        }
        if (planned == null) {
            return null;
        }
        List<String> status = strings(e, "realtimeStatus");
        boolean cancelled = bool(e, "isCancelled")
                || status.stream().anyMatch(s -> s.toUpperCase(Locale.ROOT).contains("CANCELLED"));
        boolean realtime = bool(e, "isRealtimeControlled") || status.contains("MONITORED") || estimated != null;

        JsonObject location = obj(e, "location");
        JsonObject props = obj(location, "properties");
        String platform = ProviderText.shortPlatform(str(props, "platformName"));
        if (platform == null) {
            platform = ProviderText.shortPlatform(str(props, "platform"));
        }
        if (platform == null && "platform".equals(str(location, "type"))) {
            platform = ProviderText.shortPlatform(str(location, "disassembledName"));
        }
        String plannedPlatform = ProviderText.shortPlatform(str(props, "plannedPlatformName"));
        if (plannedPlatform == null) {
            plannedPlatform = platform;
        }

        JsonObject transport = obj(e, "transportation");
        JsonObject product = obj(transport, "product");
        String number = str(transport, "number");
        if (number == null) {
            number = str(transport, "disassembledName");
        }
        String productName = str(product, "name");
        ProductClass productClass = EfaProducts.map(integer(product, "class"), productName, number);
        JsonObject destination = obj(transport, "destination");
        String tripId = str(obj(e, "properties"), "AVMSTripID");
        if (tripId == null && str(transport, "id") != null) {
            tripId = str(transport, "id") + "@" + planned;
        }

        return Departure.builder()
                .tripId(tripId)
                .plannedTime(planned)
                .estimatedTime(estimated)
                .cancelled(cancelled)
                .realtime(realtime)
                .plannedPlatform(plannedPlatform)
                .platform(platform)
                .lineName(str(transport, "name"))
                .lineNumber(number)
                .product(productClass)
                .productName(productName)
                .destination(str(destination, "name"))
                .destinationId(str(destination, "id"))
                .operator(str(obj(transport, "operator"), "name"))
                .stopPointId(str(location, "id"))
                .remarks(remarks(e))
                .route(str(transport, "description"))
                .via(viaAhead(str(transport, "description"), location, destination))
                .build();
    }

    /**
     * Stops still ahead, from the route text {@code transportation.description} ("Lauffen - Hausen - Meimsheim -
     * Brackenheim", sent by VVS and for some EFA-BW bus lines). The text describes the <em>line</em>, not this
     * trip: it includes stops already passed and is not guaranteed to run in the trip's direction. Stops are only
     * taken from it when the direction is unambiguous:
     * <ul>
     *   <li>the current stop appears exactly once,</li>
     *   <li>the trip's destination appears exactly once and <em>after</em> the current stop,</li>
     *   <li>no item has unbalanced parentheses (EFA writes optional parts as "Neckarwestheim (- Lauffen(N))").</li>
     * </ul>
     * Then the stops between the current stop and the destination are returned; otherwise the list is empty
     * (unknown). Example: MEX trains at Lauffen have "Tübingen - Stuttgart - Heilbronn" without Lauffen, so via is
     * empty; using the whole text would put "Heilbronn" into both directions.
     */
    static List<String> viaAhead(String route, JsonObject location, JsonObject destination) {
        if (route == null) {
            return List.of();
        }
        List<String> items = java.util.Arrays.stream(route.split("\\s+-\\s+"))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        if (items.size() < 2 || items.stream().anyMatch(EfaResponseParser::unbalanced)) {
            return List.of();
        }
        List<String> here = foldedNames(location);
        List<String> there = foldedNames(destination);
        int current = onlyIndex(items, here);
        int target = onlyIndex(items, there);
        if (current < 0 || target <= current) {
            return List.of();
        }
        return List.copyOf(items.subList(current + 1, target));
    }

    private static List<String> foldedNames(JsonObject location) {
        JsonObject parent = obj(location, "parent");
        List<String> out = new ArrayList<>();
        for (String n : new String[]{str(location, "name"), str(parent, "name"), str(obj(parent, "parent"), "name")}) {
            if (n != null) {
                out.add(dev.inkboard.transit.model.DepartureFilter.fold(n));
            }
        }
        return out;
    }

    /** Index of the only route item naming one of {@code names}; -1 if none or more than one. */
    private static int onlyIndex(List<String> items, List<String> names) {
        int found = -1;
        for (int i = 0; i < items.size(); i++) {
            String item = dev.inkboard.transit.model.DepartureFilter.fold(items.get(i));
            for (String n : names) {
                if (n.equals(item) || n.startsWith(item + " ") || n.startsWith(item + ",")
                        || n.startsWith(item + "(")) {
                    if (found >= 0) {
                        return -1;
                    }
                    found = i;
                    break;
                }
            }
        }
        return found;
    }

    private static boolean unbalanced(String item) {
        int depth = 0;
        for (char c : item.toCharArray()) {
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth < 0) {
                return true;
            }
        }
        return depth != 0;
    }

    static List<Remark> remarks(JsonObject e) {
        Set<Remark> out = new LinkedHashSet<>();
        for (JsonObject info : objects(e, "infos")) {
            List<JsonObject> links = objects(info, "infoLinks");
            if (links.isEmpty()) {
                addRemark(out, Remark.Kind.DISRUPTION, str(info, "title"), str(info, "content"));
            }
            for (JsonObject link : links) {
                String title = str(link, "subtitle");
                if (title == null) {
                    title = str(link, "urlText");
                }
                if (title == null) {
                    title = str(link, "title");
                }
                String content = str(link, "content");
                if (content == null) {
                    content = str(link, "htmlText");
                }
                addRemark(out, Remark.Kind.DISRUPTION, title, content);
            }
        }
        for (JsonObject hint : objects(e, "hints")) {
            String type = str(hint, "type");
            Remark.Kind kind = type == null || type.equalsIgnoreCase("Timetable")
                    ? Remark.Kind.ATTRIBUTE : Remark.Kind.REALTIME;
            addRemark(out, kind, str(hint, "content"), null);
        }
        return List.copyOf(out);
    }

    private static void addRemark(Set<Remark> out, Remark.Kind kind, String title, String text) {
        String t = ProviderText.stripHtml(title);
        String body = ProviderText.stripHtml(text);
        if (t == null) {
            t = body;
        }
        if (t != null) {
            out.add(new Remark(kind, t, body));
        }
    }

    private static GeoPoint coordinates(JsonObject loc) {
        JsonArray coord = arr(loc, "coord");
        if (coord == null || coord.size() < 2) {
            return null;
        }
        Double lat = decimal(coord.get(0));
        Double lon = decimal(coord.get(1));
        // without coordOutputFormat=WGS84 EFA answers in its own projection (values in the millions): ignore
        return lat == null || lon == null ? null : GeoPoint.ofNullable(lat, lon);
    }

    private static Set<ProductClass> products(JsonObject loc) {
        Set<ProductClass> products = EnumSet.noneOf(ProductClass.class);
        JsonArray classes = arr(loc, "productClasses");
        if (classes != null) {
            classes.forEach(v -> {
                Double d = decimal(v);
                // only whole numbers in the int range (a product class); no narrowing of 1.5 or 1e12
                if (d != null && d == Math.rint(d) && Math.abs(d) <= Integer.MAX_VALUE) {
                    ProductClass p = EfaProducts.mapClass(d.intValue());
                    if (p != null) {
                        products.add(p);
                    }
                }
            });
        }
        return products;
    }

    /** Text of the {@code systemMessages} errors, or {@code null} if there are none. */
    static String errorText(JsonObject root) {
        List<String> errors = new ArrayList<>();
        for (JsonObject m : objects(root, "systemMessages")) {
            if ("error".equalsIgnoreCase(str(m, "type"))) {
                String text = str(m, "text");
                String code = str(m, "code");
                String module = str(m, "module");
                errors.add((module == null ? "" : module + " ") + (code == null ? "" : code)
                        + (text == null ? "" : " " + text));
            }
        }
        return errors.isEmpty() ? null : String.join("; ", errors).strip();
    }
}
