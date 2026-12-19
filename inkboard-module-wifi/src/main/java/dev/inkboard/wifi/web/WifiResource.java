package dev.inkboard.wifi.web;

import dev.inkboard.spi.render.WidgetPreviews;
import dev.inkboard.spi.util.Causes;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.ApiResponses;
import dev.inkboard.spi.web.JsonRequests;
import dev.inkboard.spi.web.PathIds;
import dev.inkboard.wifi.qr.WifiWarnings;
import dev.inkboard.wifi.store.PasswordChange;
import dev.inkboard.wifi.store.WifiInput;
import dev.inkboard.wifi.store.WifiNetwork;
import dev.inkboard.wifi.store.WifiNetworkService;
import dev.inkboard.wifi.widget.WifiQrWidget;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.NoSuchElementException;

/**
 * Admin API of the Wi-Fi module (behind the core's admin session and CSRF check).
 *
 * <pre>
 * GET    /api/admin/wifi/networks                Network[] by name (never the password: hasPassword)
 * POST   /api/admin/wifi/networks                {name, ssid, security?: WPA|WEP|nopass, password?, hidden?}
 *                                                -> 201 Network
 * GET    /api/admin/wifi/networks/{id}           Network
 * PUT    /api/admin/wifi/networks/{id}           {version, only the given properties} -> Network;
 *                                                409 conflict {current}; password absent = unchanged
 * DELETE /api/admin/wifi/networks/{id}           204
 * GET    /api/admin/wifi/networks/{id}/preview.png?target=&amp;lang=&amp;w=&amp;h=
 *                                                the wifi.qr widget for this network through the core's
 *                                                render pipeline (8-bit gray PNG, no-store)
 * </pre>
 */
@Path("/admin/wifi")
public class WifiResource {

    @Inject
    private WifiNetworkService networks;

    @Inject
    private WifiQrWidget widget;

    @Inject
    private WidgetPreviews previews;

    @GET
    @Path("/networks")
    public Response list() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (WifiNetwork network : networks.networks()) {
            array.add(json(network));
        }
        return ApiResponses.json(200, array.build());
    }

    @POST
    @Path("/networks")
    @Consumes("application/json")
    public Response create(byte[] body) {
        WifiInput input = WifiInput.merge(null, JsonRequests.object(body));
        WifiNetwork created = networks.create(input);
        return ApiResponses.json(201, json(created, typedPassword(input)));
    }

    @GET
    @Path("/networks/{id}")
    public Response get(@PathParam("id") String id) {
        return ApiResponses.json(200, json(networks.network(PathIds.require(id, "Network"))));
    }

    @PUT
    @Path("/networks/{id}")
    @Consumes("application/json")
    public Response update(@PathParam("id") String id, byte[] body) {
        long networkId = PathIds.require(id, "Network");
        WifiNetwork base = networks.network(networkId);
        JsonObject input = JsonRequests.object(body);
        JsonValue version = input.get("version");
        if (!(version instanceof JsonNumber number) || !number.isIntegral() || number.bigDecimalValue().signum() < 0
                || number.bigDecimalValue().compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
            throw ApiError.invalid("version: required, a whole number from 0 to " + Integer.MAX_VALUE);
        }
        WifiNetwork updated;
        WifiInput merged = WifiInput.merge(base, input);
        try {
            updated = networks.update(networkId, number.intValue(), merged);
        } catch (RuntimeException e) {
            for (Throwable cause : Causes.chain(e)) {
                if (cause instanceof WifiNetworkService.ConflictException conflict) {
                    throw ApiError.conflict(conflict.getMessage(), json(conflict.current()));
                }
            }
            throw e;
        }
        return ApiResponses.json(200, json(updated, typedPassword(merged)));
    }

    /** The password sent with this request (for its warnings only), {@code null} if it was kept or removed. */
    private static String typedPassword(WifiInput input) {
        return input.passwordChange() == PasswordChange.SET ? input.password() : null;
    }

    @DELETE
    @Path("/networks/{id}")
    public Response delete(@PathParam("id") String id) {
        networks.delete(PathIds.require(id, "Network"));
        return ApiResponses.noContent();
    }

    /**
     * The QR code as the Kindle would show it, so the admin can test it with a phone before placing the widget.
     * Uses the stored network (never a draft password) and the widget's defaults otherwise.
     *
     * @param targetId target whose canvas and language are used; empty: the defaults of a new target
     * @param lang     {@code de} or {@code en}, overrides the target's language
     * @param w        width in grid cells (default 6)
     * @param h        height in grid cells (default 6)
     */
    @GET
    @Path("/networks/{id}/preview.png")
    public Response preview(@PathParam("id") String id, @QueryParam("target") String targetId,
            @QueryParam("lang") String lang, @QueryParam("w") Integer w, @QueryParam("h") Integer h) {
        WifiNetwork network = networks.network(PathIds.require(id, "Network"));
        Locale locale = lang == null || lang.isBlank() ? null : switch (lang.strip()) {
            case "de" -> Locale.GERMANY;
            case "en" -> Locale.UK;
            default -> throw ApiError.invalid("lang: must be de or en");
        };
        int width = w == null ? 6 : w;
        int height = h == null ? 6 : h;
        if (width < 1 || width > 12 || height < 1 || height > 30) {
            throw ApiError.invalid("w: 1 to 12, h: 1 to 30");
        }
        JsonObject config = Json.createObjectBuilder().add(WifiQrWidget.NETWORK, Long.toString(network.id())).build();
        byte[] png;
        try {
            png = previews.widgetPng(widget, config, width, height,
                    targetId == null || targetId.isBlank() ? null : targetId.strip(), locale, null);
        } catch (NoSuchElementException e) {
            throw ApiError.notFound("Target");
        }
        return Response.ok(png, "image/png").header("Cache-Control", ApiResponses.NO_STORE).build();
    }

    static JsonObject json(WifiNetwork network) {
        return json(network, null);
    }

    /**
     * The network as the API shows it. {@code warnings}: valid values that some phones handle differently (see
     * {@link WifiWarnings}); the SSID is checked always, the password only in the response to the request that set it.
     */
    static JsonObject json(WifiNetwork network, String typedPassword) {
        JsonArrayBuilder warnings = Json.createArrayBuilder();
        WifiWarnings.of(network.ssid(), typedPassword).forEach(warnings::add);
        return Json.createObjectBuilder()
                .add("id", Long.toString(network.id()))
                .add("name", network.name())
                .add("ssid", network.ssid())
                .add("security", network.security().wireName())
                .add("hidden", network.hidden())
                .add("hasPassword", network.hasPassword())
                .add("version", network.version())
                .add("createdAt", Instant.ofEpochMilli(network.createdMs()).toString())
                .add("updatedAt", Instant.ofEpochMilli(network.updatedMs()).toString())
                .add("warnings", warnings)
                .build();
    }
}
