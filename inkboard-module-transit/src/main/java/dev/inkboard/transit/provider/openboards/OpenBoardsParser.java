package dev.inkboard.transit.provider.openboards;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.ProductClass;
import dev.inkboard.transit.model.Remark;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.ProviderText;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static dev.inkboard.transit.provider.JsonValues.arr;
import static dev.inkboard.transit.provider.JsonValues.bool;
import static dev.inkboard.transit.provider.JsonValues.integer;
import static dev.inkboard.transit.provider.JsonValues.obj;
import static dev.inkboard.transit.provider.JsonValues.objects;
import static dev.inkboard.transit.provider.JsonValues.str;
import static dev.inkboard.transit.provider.JsonValues.strings;

/**
 * Parser for the OpenBoards {@code DepartureBoardResponse} (media type {@code application/vnd.de.db.ris+json}),
 * written against the OpenAPI document of OpenBoards 1.0.3 on the DB API Marketplace (2026-12-06).
 * <b>Not verified against the live API</b> (no credentials yet).
 *
 * <p>Mapping: {@code timeSchedule} → planned; {@code time} → estimated if {@code timeType} is {@code PREVIEW} or
 * {@code REAL} (for {@code SCHEDULE} there is no real-time value); {@code cancelled} or
 * {@code journeyInfo.journeyCancelled} → cancelled; {@code platformSchedule.name} / {@code platform.name};
 * {@code transport.line.name} (else category + journey number) → line number; {@code transport.type}
 * (or {@code replacementTransport.realType}) → product; {@code direction.texts[0]} (else the destination stop
 * name) → destination; {@code administrations[].operatorName} → operator; message ids → remarks.
 */
public final class OpenBoardsParser {

    private OpenBoardsParser() {
    }

    public static List<Departure> parseDepartures(JsonObject root, ZoneId zone) {
        JsonArray departures = arr(root, "departures");
        if (departures == null) {
            throw new TransitProviderException(Kind.PARSE, "OpenBoards response has no 'departures'", null, true);
        }
        Map<String, String> stopNames = stopNames(root);
        Map<String, String> operators = new HashMap<>();
        for (JsonObject a : objects(root, "administrations")) {
            String id = str(a, "administrationId");
            String name = str(a, "operatorName");
            if (id != null && name != null) {
                operators.put(id, name);
            }
        }
        Map<Integer, Remark> messages = messages(obj(root, "messages"));

        List<Departure> result = new ArrayList<>(departures.size());
        for (JsonObject d : objects(root, "departures")) {
            Departure parsed = parseDeparture(d, zone, stopNames, operators, messages);
            if (parsed != null) {
                result.add(parsed);
            }
        }
        return result;
    }

    private static Departure parseDeparture(JsonObject d, ZoneId zone, Map<String, String> stopNames,
                                            Map<String, String> operators, Map<Integer, Remark> messages) {
        Instant time = ProviderText.parseTime(str(d, "time"), zone);
        Instant planned = ProviderText.parseTime(str(d, "timeSchedule"), zone);
        if (planned == null) {
            planned = time;
        }
        if (planned == null) {
            return null;
        }
        String timeType = str(d, "timeType");
        boolean realtime = "PREVIEW".equals(timeType) || "REAL".equals(timeType);
        Instant estimated = realtime ? time : null;

        JsonObject journey = obj(d, "journeyInfo");
        boolean cancelled = bool(d, "cancelled") || bool(journey, "journeyCancelled");

        JsonObject transport = obj(d, "transport");
        String category = str(transport, "category");
        Integer journeyNumber = integer(transport, "journeyNumber");
        String line = str(obj(transport, "line"), "name");
        if (line == null && category != null) {
            line = journeyNumber == null ? category : category + " " + journeyNumber;
        }
        String type = str(transport, "type");
        String replacementType = str(obj(transport, "replacementTransport"), "realType");
        ProductClass product = mapType(replacementType != null ? replacementType : type);

        JsonObject direction = obj(transport, "direction");
        List<String> directionTexts = strings(direction, "texts");
        String destinationId = str(obj(journey, "destination"), "evaNumber");
        String destination = directionTexts.isEmpty() ? stopNames.get(destinationId) : directionTexts.getFirst();

        JsonObject platform = obj(d, "platform");
        String platformName = ProviderText.shortPlatform(str(platform, "name"));
        String plannedPlatform = ProviderText.shortPlatform(str(obj(d, "platformSchedule"), "name"));
        if (plannedPlatform == null) {
            plannedPlatform = platformName;
        }
        String stopPoint = str(platform, "ifopt");
        if (stopPoint == null) {
            stopPoint = str(d, "evaNumber");
        }

        List<Remark> remarks = new ArrayList<>();
        JsonArray ids = arr(d, "messages");
        if (ids != null) {
            ids.forEach(v -> {
                Integer id = v instanceof jakarta.json.JsonNumber n ? JsonValues.exactInt(n) : null;
                if (id != null) {
                    Remark r = messages.get(id);
                    if (r != null && !remarks.contains(r)) {
                        remarks.add(r);
                    }
                }
            });
        }

        return Departure.builder()
                .tripId(str(d, "journeyId"))
                .plannedTime(planned)
                .estimatedTime(estimated)
                .cancelled(cancelled)
                .realtime(realtime)
                .plannedPlatform(plannedPlatform)
                .platform(platformName)
                .lineName(str(transport, "journeyDescription"))
                .lineNumber(line)
                .product(product)
                .productName(category)
                .destination(destination)
                .destinationId(destinationId)
                .operator(operators.get(str(transport, "administrationId")))
                .stopPointId(stopPoint)
                .remarks(remarks)
                .via(via(transport, stopNames))
                .build();
    }

    /**
     * Names of {@code transport.via} (documented as via stops of the further route, "Via-Halte im weiteren
     * Laufweg"), in response order; unknown EVA numbers are skipped.
     */
    private static List<String> via(JsonObject transport, Map<String, String> stopNames) {
        List<String> out = new ArrayList<>();
        for (JsonObject v : objects(transport, "via")) {
            String name = stopNames.get(str(v, "evaNumber"));
            if (name != null && !out.contains(name)) {
                out.add(name);
            }
        }
        return out;
    }

    /** Maps the documented {@code transport.type} values. */
    static ProductClass mapType(String type) {
        if (type == null) {
            return ProductClass.OTHER;
        }
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "HIGH_SPEED_TRAIN", "INTERCITY_TRAIN" -> ProductClass.LONG_DISTANCE_TRAIN;
            case "INTER_REGIONAL_TRAIN", "REGIONAL_TRAIN", "CHARTER_TRAIN" -> ProductClass.REGIONAL_TRAIN;
            case "CITY_TRAIN" -> ProductClass.S_BAHN;
            case "SUBWAY" -> ProductClass.U_BAHN;
            case "TRAM" -> ProductClass.TRAM;
            case "BUS", "SHUTTLE" -> ProductClass.BUS;
            case "FERRY" -> ProductClass.FERRY;
            default -> ProductClass.OTHER;
        };
    }

    private static Map<String, String> stopNames(JsonObject root) {
        Map<String, String> names = new HashMap<>();
        for (JsonObject sp : objects(root, "stopPlaces")) {
            String eva = str(sp, "evaNumber");
            String name = localized(objects(sp, "localizedNames"), "name");
            if (eva != null && name != null) {
                names.put(eva, name);
            }
        }
        return names;
    }

    private static Map<Integer, Remark> messages(JsonObject messages) {
        Map<Integer, Remark> out = new HashMap<>();
        addMessages(out, objects(messages, "disruptions"), Remark.Kind.DISRUPTION);
        addMessages(out, objects(messages, "notes"), Remark.Kind.DISRUPTION);
        addMessages(out, objects(messages, "risCauseCodes"), Remark.Kind.REALTIME);
        addMessages(out, objects(messages, "risQualityDeviations"), Remark.Kind.ATTRIBUTE);
        addMessages(out, objects(messages, "attributes"), Remark.Kind.ATTRIBUTE);
        return out;
    }

    private static void addMessages(Map<Integer, Remark> out, List<JsonObject> list, Remark.Kind kind) {
        for (JsonObject m : list) {
            Integer id = integer(m, "messageID");
            List<JsonObject> descriptions = objects(m, "descriptions");
            String text = ProviderText.stripHtml(localized(descriptions, "text"));
            String shortText = ProviderText.stripHtml(localized(descriptions, "textShort"));
            String title = shortText != null ? shortText : text;
            if (id != null && title != null) {
                out.put(id, new Remark(kind, title, text));
            }
        }
    }

    /** Value of {@code field} from the German entry, else from the first entry that has it. */
    private static String localized(List<JsonObject> entries, String field) {
        for (JsonObject e : entries) {
            if ("deu".equals(str(e, "language")) && str(e, field) != null) {
                return str(e, field);
            }
        }
        for (JsonObject e : entries) {
            if (str(e, field) != null) {
                return str(e, field);
            }
        }
        return null;
    }

    /** "title: detail" of an RFC 7807 problem response, or {@code null} if the body is not one. */
    public static String problemText(JsonObject problem) {
        String title = str(problem, "title");
        String detail = str(problem, "detail");
        if (title == null && detail == null) {
            return null;
        }
        return title == null ? detail : detail == null ? title : title + ": " + detail;
    }
}
