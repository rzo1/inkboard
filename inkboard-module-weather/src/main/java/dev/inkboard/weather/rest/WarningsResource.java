package dev.inkboard.weather.rest;

import dev.inkboard.spi.target.TargetInfo;
import dev.inkboard.spi.web.JsonOut;
import dev.inkboard.weather.dwd.DwdAttribution;
import dev.inkboard.weather.service.WarningsScheduler;
import dev.inkboard.weather.service.WarningsService;
import dev.inkboard.weather.service.WarningsSettings;
import dev.inkboard.weather.warnings.LocationKey;
import dev.inkboard.weather.warnings.Warning;
import dev.inkboard.weather.warnings.WarningTexts;
import dev.inkboard.weather.warnings.WarningsState;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Admin API of the DWD warnings ({@code /api/admin/weather/warnings}, admin session and CSRF check of the core):
 * <ul>
 *   <li>{@code GET /admin/weather/warnings}: refresh interval, per location in use (targets with the widget) the
 *       last successful fetch, last attempt and error, and the current warnings; targets with the widget but
 *       without a location.</li>
 *   <li>{@code PUT /admin/weather/warnings/settings} {@code {"intervalMinutes": 15}}: refresh interval, 10-60.</li>
 *   <li>{@code POST /admin/weather/warnings/refresh}: fetch all locations now, in the background (202).</li>
 * </ul>
 * Nothing here fetches on the request thread.
 */
@Path("/admin/weather/warnings")
@ApplicationScoped
public class WarningsResource {

    @Inject
    private WarningsScheduler scheduler;

    @Inject
    private WarningsService warnings;

    @Inject
    private WarningsSettings settings;

    @GET
    public Response overview() {
        Duration interval = settings.interval();
        WarningsScheduler.Usage usage = scheduler.usage();
        Instant now = warnings.now();
        JsonArrayBuilder locations = Json.createArrayBuilder();
        for (Map.Entry<LocationKey, List<TargetInfo>> entry : usage.located().entrySet()) {
            locations.add(locationJson(entry.getKey(), entry.getValue(), warnings.state(entry.getKey()), now));
        }
        JsonArrayBuilder without = Json.createArrayBuilder();
        usage.withoutLocation().forEach(target -> without.add(targetJson(target)));
        return WeatherResource.json(200, Json.createObjectBuilder()
                .add("settings", settingsJson(interval))
                .add("attribution", Json.createObjectBuilder()
                        .add("de", DwdAttribution.GERMAN).add("en", DwdAttribution.ENGLISH))
                .add("locations", locations)
                .add("targetsWithoutLocation", without)
                .build());
    }

    @PUT
    @Path("/settings")
    @Consumes("application/json")
    public Response saveSettings(byte[] body) {
        JsonObject json = WeatherResource.object(body);
        JsonValue value = json.get("intervalMinutes");
        java.math.BigDecimal decimal = value instanceof JsonNumber number ? number.bigDecimalValue() : null;
        if (decimal == null || decimal.stripTrailingZeros().scale() > 0
                || decimal.compareTo(java.math.BigDecimal.valueOf(WarningsSettings.MIN_MINUTES)) < 0
                || decimal.compareTo(java.math.BigDecimal.valueOf(WarningsSettings.MAX_MINUTES)) > 0) {
            throw WeatherResource.error(400, "validation_failed", "intervalMinutes: a whole number between "
                    + WarningsSettings.MIN_MINUTES + " and " + WarningsSettings.MAX_MINUTES + " is required");
        }
        settings.setIntervalMinutes(decimal.intValueExact());
        return WeatherResource.json(200, settingsJson(settings.interval()).build());
    }

    @POST
    @Path("/refresh")
    public Response refresh() {
        scheduler.requestRefresh();
        return WeatherResource.json(202, Json.createObjectBuilder().add("scheduled", true).build());
    }

    // ---- JSON ------------------------------------------------------------------------------

    static JsonObjectBuilder settingsJson(Duration interval) {
        return Json.createObjectBuilder()
                .add("intervalMinutes", interval.toMinutes())
                .add("minIntervalMinutes", WarningsSettings.MIN_MINUTES)
                .add("maxIntervalMinutes", WarningsSettings.MAX_MINUTES)
                .add("staleAfterMinutes", WarningsSettings.staleAfter(interval).toMinutes());
    }

    static JsonObjectBuilder locationJson(LocationKey location, List<TargetInfo> targets, WarningsState state,
            Instant now) {
        JsonArrayBuilder targetArray = Json.createArrayBuilder();
        targets.forEach(target -> targetArray.add(targetJson(target)));
        ZoneId zone = targets.isEmpty() ? ZoneId.of("Europe/Berlin") : targets.get(0).zone();
        JsonArrayBuilder warningArray = Json.createArrayBuilder();
        state.data().ifPresent(set -> set.current(now).forEach(w -> warningArray.add(warningJson(w, zone, now))));
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", location.id())
                .add("latitude", location.latitude())
                .add("longitude", location.longitude())
                .add("sourceId", WarningsScheduler.SOURCE_PREFIX + location.id())
                .add("targets", targetArray)
                .add("areaName", state.data().map(set -> set.areaName()).orElse(""));
        JsonOut.put(json, "fetchedAt", state.fetchedAt());
        JsonOut.put(json, "lastAttempt", state.lastAttempt());
        JsonOut.put(json, "lastError", state.lastError());
        return json.add("warnings", warningArray);
    }

    static JsonObjectBuilder warningJson(Warning warning, ZoneId zone, Instant now) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", warning.id())
                .add("event", localized(locale -> WarningTexts.event(warning, locale)))
                .add("level", warning.level())
                .add("rank", warning.rank())
                .add("kind", warning.kind().name())
                .add("group", warning.group().name())
                .add("levelText", localized(locale -> WarningTexts.level(warning, locale)))
                .add("period", localized(locale -> WarningTexts.period(warning, zone, locale)))
                .add("headline", warning.headline())
                .add("active", warning.isActive(now))
                .add("onset", warning.onset().toString());
        JsonOut.put(json, "expires", warning.expires());
        return json;
    }

    private static JsonObjectBuilder targetJson(TargetInfo target) {
        return Json.createObjectBuilder().add("targetId", target.id()).add("name", target.name());
    }

    private static JsonObjectBuilder localized(java.util.function.Function<Locale, String> text) {
        return Json.createObjectBuilder().add("de", text.apply(Locale.GERMAN)).add("en", text.apply(Locale.ENGLISH));
    }
}
