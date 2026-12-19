package dev.inkboard.core.kindle;

import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.TelemetryPolicy;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.core.web.Responses;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

/**
 * The kindle-dash files of a target, rendered with its URL, token, size, time zone and current refresh schedule
 * (dense inside transit windows, see {@link RefreshHintSchedule}); see {@code kindle/README.md}.
 *
 * <pre>
 * GET /api/admin/targets/{id}/kindle-dash/inkboard-kindle.zip    the whole package (install.sh, ..., local/*)
 * GET /api/admin/targets/{id}/kindle-dash/fetch-dashboard.sh     local/fetch-dashboard.sh (contains the token)
 * GET /api/admin/targets/{id}/kindle-dash/env.sh                 local/env.sh
 *     ?server=http://host:port   the URL the Kindle reaches Inkboard at (default: scheme, host and port of this request)
 * </pre>
 *
 * Admin session required (everything under {@code /api/admin}); answers are attachments and never cacheable. The
 * token is part of the body only: it is never logged, and the access log records paths without query strings.
 * A target whose token cannot be decrypted (database restored without its {@code secret.key}) answers 409
 * {@code token_unreadable}: generate a new token first.
 */
@Path("/admin/targets/{id}/kindle-dash")
public class KindleDashResource {

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private ScheduleGenerator schedules;

    @Inject
    private Clock clock;

    @GET
    @Path("/inkboard-kindle.zip")
    public Response zip(@PathParam("id") String id, @QueryParam("server") String server, @Context UriInfo uri) {
        KindleDashPackage.Values values = values(id, server, uri);
        return attachment(KindleDashPackage.zip(values), "application/zip",
                "inkboard-kindle-" + values.targetId() + ".zip");
    }

    @GET
    @Path("/fetch-dashboard.sh")
    public Response fetchScript(@PathParam("id") String id, @QueryParam("server") String server,
            @Context UriInfo uri) {
        return attachment(KindleDashPackage.fetchScript(values(id, server, uri)).getBytes(StandardCharsets.UTF_8),
                "text/x-shellscript; charset=UTF-8", "fetch-dashboard.sh");
    }

    @GET
    @Path("/env.sh")
    public Response envScript(@PathParam("id") String id, @QueryParam("server") String server,
            @Context UriInfo uri) {
        return attachment(KindleDashPackage.envScript(values(id, server, uri)).getBytes(StandardCharsets.UTF_8),
                "text/x-shellscript; charset=UTF-8", "env.sh");
    }

    private KindleDashPackage.Values values(String id, String server, UriInfo uri) {
        TargetEntity target = targets.target(id);
        String token = kindle.token(target).orElseThrow(() -> new ApiException(409, "token_unreadable",
                "The access token of this target cannot be read; generate a new one first"));
        String serverUrl = serverUrl(server, uri.getBaseUri());
        ZoneId zone = TargetData.zoneOrDefault(target.getTimezone());
        KindleDashPackage.Values values = new KindleDashPackage.Values(serverUrl, target.getId(), token,
                TelemetryPolicy.INKBOARD_SCRIPT_VERSION, target.getWidth(), target.getHeight(),
                URI.create(serverUrl).getHost(), zone.getId(), PosixTimeZone.of(zone, clock.instant()),
                RefreshHintSchedule.fallbackExpression(target), schedules.schedule(target, clock.instant()).header(),
                KindleDashPackage.SLEEP_SCREEN_INTERVAL);
        // fail here with 400 (server URL) or 500 (anything else: a bug), before any byte is sent
        try {
            KindleDashPackage.fetchScript(values);
            KindleDashPackage.envScript(values);
        } catch (KindleDashPackage.InvalidValueException e) {
            if ("INKBOARD_SERVER_URL".equals(e.key()) || "INKBOARD_WIFI_TEST_HOST".equals(e.key())) {
                throw invalidServer();
            }
            throw new IllegalStateException("kindle-dash values of target " + target.getId() + " refused: "
                    + e.getMessage());
        }
        return values;
    }

    private static final String SERVER_RULE = "server: must be http(s)://host[:port] with the characters "
            + "A-Z a-z 0-9 . : - (host name or IPv4 address the Kindle can reach) and a port 1-65535";

    /**
     * The server URL: {@code server} if given, else the scheme, host and port of this request (behind a reverse
     * proxy: what the proxy forwarded). Only scheme, host and port are kept; anything else is refused.
     */
    static String serverUrl(String server, URI base) {
        URI uri;
        if (server == null || server.isBlank()) {
            uri = base;
        } else {
            try {
                uri = new URI(server.strip());
            } catch (java.net.URISyntaxException e) {
                throw invalidServer();
            }
            boolean onlyRoot = uri.getRawPath() == null || uri.getRawPath().isEmpty() || uri.getRawPath().equals("/");
            if (!onlyRoot || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
                throw invalidServer();
            }
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (!List.of("http", "https").contains(scheme) || host == null || host.isEmpty()
                || !host.matches("[A-Za-z0-9.-]{1,253}")) {
            throw invalidServer();
        }
        int port = uri.getPort();
        if (port == 0 || port > 65_535) {
            throw invalidServer();
        }
        return scheme + "://" + host + (port < 0 ? "" : ":" + port);
    }

    /** 400 validation_failed naming the server URL (the API message and the rule as detail). */
    private static ApiException invalidServer() {
        return new ApiException(400, "validation_failed", "The server URL is not valid", List.of(SERVER_RULE));
    }

    private static Response attachment(byte[] body, String type, String filename) {
        return Response.ok(body, type)
                .header("Cache-Control", Responses.NO_STORE)
                .header("Content-Disposition", "attachment; filename=\"" + filename + "\"")
                .build();
    }
}
