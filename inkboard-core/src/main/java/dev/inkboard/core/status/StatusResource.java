package dev.inkboard.core.status;

import dev.inkboard.core.target.BatterySampleEntity;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.TargetStatus;
import dev.inkboard.core.target.TelemetryPolicy;
import dev.inkboard.core.web.Responses;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObjectBuilder;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import java.time.Instant;

/**
 * {@code GET /api/admin/status}: data of the status page. Per target the status (state and flags), last seen, when
 * the next request is expected, the last reported telemetry (battery, charging, Wi-Fi, firmware, model code and
 * name, uptime, script version and the expected one, result of the previous fetch, the optional extras) and the
 * battery trend of the last days; per data source the last successful fetch, the last error and when it is
 * fetched next ({@code nextAttempt}, {@code null}: on demand).
 */
@Path("/admin/status")
public class StatusResource {

    @Inject
    private TargetService targets;

    @Inject
    private DataSourceStatusRegistry sources;

    @Inject
    private dev.inkboard.core.kindle.ScheduleGenerator schedules;

    @Inject
    private java.time.Clock clock;

    @GET
    public Response status() {
        JsonArrayBuilder targetArray = Json.createArrayBuilder();
        for (TargetEntity target : targets.targets()) {
            TargetStatus status = targets.status(target);
            JsonArrayBuilder flags = Json.createArrayBuilder();
            status.flags().forEach(flags::add);
            JsonObjectBuilder json = Json.createObjectBuilder()
                    .add("id", target.getId())
                    .add("name", target.getName())
                    .add("state", status.state().name())
                    .add("flags", flags)
                    .add("refreshSeconds", target.getRefreshSeconds());
            dev.inkboard.core.target.QuietHours quiet = target.getQuietHours();
            if (quiet == null) {
                json.addNull("quietHours");
            } else {
                json.add("quietHours", Json.createObjectBuilder().add("start", quiet.start()).add("end", quiet.end()));
            }
            json.add("refreshPlan", dev.inkboard.core.kindle.BatteryEstimate.plan(schedules.schedule(target, clock.instant()),
                    dev.inkboard.core.target.TargetData.zoneOrDefault(target.getTimezone()), clock.instant()));
            time(json, "lastSeen", target.getLastSeenMs() == null ? null : Instant.ofEpochMilli(target.getLastSeenMs()));
            time(json, "expectedNext", targets.expectedContact(target));
            value(json, "battery", target.getLastBattery());
            value(json, "charging", target.getLastCharging());
            value(json, "wifi", target.getLastWifi());
            value(json, "firmware", target.getLastFirmware());
            value(json, "model", target.getLastModel());
            value(json, "modelName", KindleModels.name(target.getLastModel()));
            value(json, "uptimeSeconds", target.getLastUptimeSeconds());
            value(json, "script", target.getLastScript());
            json.add("scriptExpected", TelemetryPolicy.INKBOARD_SCRIPT_VERSION);
            value(json, "scheduled", target.getLastScheduled());
            value(json, "lastResult", target.getLastResult());
            value(json, "temperature", target.getLastTemperature());
            value(json, "storageMiB", target.getLastStorageMiB());
            value(json, "memoryMiB", target.getLastMemoryMiB());
            JsonArrayBuilder history = Json.createArrayBuilder();
            for (BatterySampleEntity sample : targets.batteryHistory(target.getId())) {
                JsonObjectBuilder point = Json.createObjectBuilder()
                        .add("time", Instant.ofEpochMilli(sample.getSampledMs()).toString())
                        .add("level", sample.getLevel());
                value(point, "charging", sample.getCharging());
                history.add(point);
            }
            json.add("batteryHistory", history);
            targetArray.add(json);
        }
        JsonArrayBuilder sourceArray = Json.createArrayBuilder();
        for (DataSourceStatusRegistry.Entry entry : sources.entries()) {
            JsonObjectBuilder json = Json.createObjectBuilder()
                    .add("id", entry.sourceId())
                    .add("label", entry.label().toJson());
            time(json, "lastSuccess", entry.lastSuccess());
            time(json, "lastFailure", entry.lastFailure());
            time(json, "nextAttempt", entry.nextAttempt());
            value(json, "lastError", entry.lastError());
            if (entry.lastErrorText() == null) {
                json.addNull("lastErrorText");
            } else {
                json.add("lastErrorText", entry.lastErrorText().toJson());
            }
            sourceArray.add(json);
        }
        return Responses.json(Json.createObjectBuilder().add("targets", targetArray).add("dataSources", sourceArray));
    }

    private static void time(JsonObjectBuilder json, String key, Instant value) {
        if (value == null) {
            json.addNull(key);
        } else {
            json.add(key, value.toString());
        }
    }

    private static void value(JsonObjectBuilder json, String key, Object value) {
        switch (value) {
            case null -> json.addNull(key);
            case Integer number -> json.add(key, number);
            case Long number -> json.add(key, number);
            case Boolean flag -> json.add(key, flag);
            default -> json.add(key, value.toString());
        }
    }
}
