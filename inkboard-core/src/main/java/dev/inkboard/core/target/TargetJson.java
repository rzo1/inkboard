package dev.inkboard.core.target;

import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.GridGeometry;
import dev.inkboard.core.render.PageLayout;
import dev.inkboard.core.render.RenderService;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.time.Instant;
import java.util.List;

/** JSON representations of targets, pages and widgets in the admin API. */
final class TargetJson {

    private TargetJson() {
    }

    /**
     * @param accessToken the token in clear text; only the admin API shows it. {@code null} if the stored token
     *                    cannot be decrypted with this installation's key: then {@code accessToken} and
     *                    {@code imagePath} are {@code null} and {@code tokenUnreadable} is {@code true}, so the
     *                    web app offers to regenerate it
     */
    static JsonObjectBuilder target(TargetEntity target, String accessToken, int pageCount, TargetStatus status) {
        TargetData data = TargetData.of(target);
        PageLayout layout = RenderService.layout(data);
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", target.getId())
                .add("version", target.getSettingsVersion())
                .add("name", target.getName())
                .add("width", target.getWidth())
                .add("height", target.getHeight())
                .add("rotation", target.getRotation())
                .add("grayLevels", target.getGrayLevels())
                .add("locale", target.getLocale())
                .add("timezone", target.getTimezone());
        addNullable(json, "latitude", target.getLatitude());
        addNullable(json, "longitude", target.getLongitude());
        json.add("refreshSeconds", target.getRefreshSeconds())
                .add("footerEnabled", target.isFooterEnabled())
                .add("footerCorner", data.footer().corner().id())
                .add("footerBattery", target.isFooterBattery())
                .add("quietHours", quietHours(target.getQuietHours()))
                .add("tokenUnreadable", accessToken == null);
        addNullable(json, "accessToken", accessToken);
        addNullable(json, "imagePath",
                accessToken == null ? null : "/api/targets/" + target.getId() + "/image.png?token=" + accessToken);
        json.add("grid", grid(layout, data.footer()))
                .add("pageCount", pageCount);
        if (target.getLastSeenMs() == null) {
            json.addNull("lastSeen");
        } else {
            json.add("lastSeen", Instant.ofEpochMilli(target.getLastSeenMs()).toString());
        }
        addNullable(json, "battery", target.getLastBattery());
        JsonArrayBuilder flags = Json.createArrayBuilder();
        status.flags().forEach(flags::add);
        json.add("status", Json.createObjectBuilder().add("state", status.state().name()).add("flags", flags));
        JsonObjectBuilder telemetry = Json.createObjectBuilder();
        addNullable(telemetry, "battery", target.getLastBattery());
        addNullable(telemetry, "charging", target.getLastCharging());
        addNullable(telemetry, "wifi", target.getLastWifi());
        addNullable(telemetry, "firmware", target.getLastFirmware());
        addNullable(telemetry, "model", target.getLastModel());
        // the name of the reported model code ("Kindle Paperwhite 3"), as on the status page
        addNullable(telemetry, "modelName", dev.inkboard.core.status.KindleModels.name(target.getLastModel()));
        addNullable(telemetry, "uptimeSeconds", target.getLastUptimeSeconds());
        addNullable(telemetry, "script", target.getLastScript());
        addNullable(telemetry, "temperature", target.getLastTemperature());
        addNullable(telemetry, "storageMiB", target.getLastStorageMiB());
        addNullable(telemetry, "memoryMiB", target.getLastMemoryMiB());
        addNullable(telemetry, "scheduled", target.getLastScheduled());
        addNullable(telemetry, "lastResult", target.getLastResult());
        json.add("telemetry", telemetry);
        return json;
    }

    /** {@code {"start": "23:00", "end": "05:00"}} or JSON null. */
    static JsonValue quietHours(QuietHours quiet) {
        return quiet == null ? JsonValue.NULL
                : Json.createObjectBuilder().add("start", quiet.start()).add("end", quiet.end()).build();
    }

    private static void addNullable(JsonObjectBuilder json, String key, Object value) {
        switch (value) {
            case null -> json.addNull(key);
            case Double number -> json.add(key, number);
            case Integer number -> json.add(key, number);
            case Long number -> json.add(key, number);
            case Boolean flag -> json.add(key, flag);
            default -> json.add(key, value.toString());
        }
    }

    /**
     * G1: the server-authoritative grid of the layout editor,
     * {@code {cols, rows, content: {x, y, width, height}, footer: {enabled, position, height}}}, in
     * logical canvas pixels; {@code position} is {@code top} or {@code bottom}, the height 0 when off.
     */
    static JsonObjectBuilder grid(PageLayout layout, FooterSettings footer) {
        GridGeometry grid = layout.grid();
        java.awt.Rectangle content = layout.content();
        return Json.createObjectBuilder()
                .add("cols", grid.columns())
                .add("rows", grid.rows())
                .add("content", Json.createObjectBuilder().add("x", content.x).add("y", content.y)
                        .add("width", content.width).add("height", content.height))
                .add("footer", Json.createObjectBuilder()
                        .add("enabled", layout.footer() != null)
                        .add("position", footer.corner().top() ? "top" : "bottom")
                        .add("height", layout.footer() == null ? 0 : layout.footer().height));
    }

    /** {@code Page} of the frontend contract: {@code {id, name, position, widgetCount}} plus {@code enabled}. */
    static JsonObjectBuilder page(PageEntity page, int widgetCount) {
        return Json.createObjectBuilder()
                .add("id", page.getId())
                .add("name", page.getName())
                .add("position", page.getPosition())
                .add("widgetCount", widgetCount)
                .add("enabled", page.isEnabled());
    }

    /** {@code Layout}: {@code {pageId, version, columns, rows, grid, widgets}}, widgets in stored order. */
    static JsonObjectBuilder layout(PageEntity page, PageLayout layout, FooterSettings footer,
            List<WidgetData> widgets) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        widgets.forEach(widget -> array.add(widget(widget)));
        return Json.createObjectBuilder()
                .add("pageId", page.getId())
                .add("version", page.getLayoutVersion())
                .add("columns", layout.grid().columns())
                .add("rows", layout.grid().rows())
                .add("grid", grid(layout, footer))
                .add("widgets", array);
    }

    static JsonObjectBuilder widget(WidgetData widget) {
        return Json.createObjectBuilder()
                .add("id", widget.id())
                .add("type", widget.type())
                .add("x", widget.x())
                .add("y", widget.y())
                .add("w", widget.w())
                .add("h", widget.h())
                .add("config", config(widget.config()));
    }

    private static JsonValue config(String text) {
        try (JsonReader reader = Json.createReader(new StringReader(text))) {
            return reader.readObject();
        } catch (RuntimeException e) {
            return JsonObject.EMPTY_JSON_OBJECT;
        }
    }
}
