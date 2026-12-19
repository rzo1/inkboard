package dev.inkboard.core.kindle;

import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.web.ApiExceptionMapper;
import dev.inkboard.core.web.Responses;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.core.Response;
import java.util.Optional;

/**
 * The Kindle endpoint: {@code GET /api/targets/{targetId}/image.png?token=...&battery=73&action=next|prev}.
 *
 * <p>Optional telemetry parameters ({@code battery, charging, wifi, fw, model, uptime, script, temp,
 * storage, mem, sched}) are validated by {@link Telemetry}; garbage and unknown parameters are
 * ignored and never fail the request. Every 200 carries {@code X-Inkboard-Schedule} (cron
 * expressions for the device, {@link CronSchedule}), {@code X-Inkboard-Timezone} and
 * {@code X-Inkboard-Refresh} (seconds, the refresh hint the status logic uses). There is no
 * {@code at} parameter: the device image is always rendered at the server's current time. The query string
 * contains the token, so neither this class nor the access log of the server write it out.
 *
 * <p>Public for the session filter; access is decided by the target's token. An unknown target, a
 * missing token and a wrong token all get the same 401 answer, so the endpoint does not tell
 * whether a target id exists. The image is never cacheable. A transient database state (contention,
 * timeout, database unreachable) is 503 with {@code Retry-After}, never a 4xx: the fetch script
 * retries 5xx and gives up on a 4xx.
 */
@Path("/targets")
public class KindleResource {

    @Inject
    private KindleService kindle;

    /** Request header with the target's token; if not blank, it wins over the {@code token} query parameter. */
    public static final String TOKEN_HEADER = "X-Inkboard-Token";

    @GET
    @Path("/{targetId}/image.png")
    public Response image(@PathParam("targetId") String targetId, @Context UriInfo uri,
            @jakarta.ws.rs.HeaderParam(TOKEN_HEADER) String headerToken) {
        MultivaluedMap<String, String> query = uri.getQueryParameters();
        // the header keeps the token out of URLs (and so out of any log that records them)
        // a blank header (e.g. set from an unset variable) counts as absent
        String token = headerToken != null && !headerToken.isBlank() ? headerToken : query.getFirst("token");
        // telemetry by name: unknown parameters are ignored, invalid values left out
        Telemetry telemetry = Telemetry.from(query::getFirst);
        Optional<KindleService.Image> image;
        try {
            image = kindle.fetch(targetId, token, telemetry, query.getFirst("action"));
        } catch (RuntimeException e) {
            // lock or deadlock contention, statement timeout, database unreachable: 503 + Retry-After, which the
            // fetch script retries (it treats a 4xx such as the admin API's 409 as a permanent refusal)
            Response busy = ApiExceptionMapper.deviceDatabase(e);
            if (busy != null) {
                return busy;
            }
            throw e;
        }
        if (image.isEmpty()) {
            return Responses.error(401, "unauthorized", "Unknown target or wrong token");
        }
        KindleService.Image result = image.get();
        return Response.fromResponse(Responses.png(result.png()))
                .header("X-Inkboard-Schedule", result.schedule().header())
                .header("X-Inkboard-Timezone", result.timezone())
                .header("X-Inkboard-Tz-Posix", result.posixTimeZone())
                .header("X-Inkboard-Refresh", result.refreshSeconds())
                .build();
    }
}
