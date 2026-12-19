package dev.inkboard.core.auth;

import dev.inkboard.core.auth.SessionRegistry.Session;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.core.web.Responses;
import dev.inkboard.core.web.TrustedProxies;
import dev.inkboard.spi.web.JsonRequests;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;

/**
 * Login, session state, logout and password change under {@code /api/admin} (paths of the frontend
 * API contract). See {@link AuthFilter} for the access rules.
 */
@Path("/admin")
public class AuthResource {

    @Inject
    private AuthService auth;

    @Inject
    private TrustedProxies proxies;

    @Context
    private HttpServletRequest servletRequest;

    /** The name of the single admin account in the session JSON and the optional login field. */
    public static final String USERNAME = "admin";

    private final java.security.SecureRandom random = new java.security.SecureRandom();

    /**
     * {@code {"username"?: "admin", "password": "..."}} -> session cookie and the session JSON.
     * 401 {@code invalid_credentials}, 429 {@code rate_limited}.
     */
    @POST
    @Path("/login")
    @Consumes("application/json")
    public Response login(byte[] body) {
        JsonObject json = JsonRequests.object(body);
        String username = JsonRequests.string(json, "username");
        String password = JsonRequests.string(json, "password");
        if (password == null) {
            throw ApiException.invalid("password: required");
        }
        Session old = currentSession();
        // a wrong user name is a failed login like a wrong password (rate limited, same answer)
        Session session = auth.login(username == null || USERNAME.equals(username) ? password : null, client());
        auth.logout(old);
        return Response.fromResponse(Responses.json(state(session)))
                .header("Set-Cookie", SessionCookie.set(session.token(), secure()))
                .build();
    }

    /**
     * Always 200: {@code {authenticated, username, passwordChangeRequired, csrfToken}}. Without a
     * session the CSRF token is a fresh random value for the login request (before login the filter
     * accepts any non-empty header value; a cross-site page cannot set the header at all).
     */
    @GET
    @Path("/session")
    public Response session() {
        Session session = currentSession();
        if (session == null) {
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);
            return Responses.json(Json.createObjectBuilder()
                    .add("authenticated", false)
                    .addNull("username")
                    .add("passwordChangeRequired", false)
                    .add("csrfToken", java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)));
        }
        return Responses.json(state(session));
    }

    @POST
    @Path("/logout")
    public Response logout() {
        auth.logout(currentSession());
        return Response.fromResponse(Responses.noContent())
                .header("Set-Cookie", SessionCookie.clear(secure()))
                .build();
    }

    /**
     * {@code {"currentPassword": "...", "newPassword": "..."}} -> session JSON; ends all other sessions.
     * 400 {@code validation_failed} with {@code fields.currentPassword} or {@code fields.newPassword}.
     */
    @POST
    @Path("/password")
    @Consumes("application/json")
    public Response changePassword(byte[] body) {
        Session session = currentSession();
        if (session == null) {
            throw new ApiException(401, "unauthorized", "Login required");
        }
        JsonObject json = JsonRequests.object(body);
        String current = JsonRequests.string(json, "currentPassword");
        String next = JsonRequests.string(json, "newPassword");
        java.util.List<String> missing = new java.util.ArrayList<>();
        if (current == null) {
            missing.add("currentPassword: required");
        }
        if (next == null) {
            missing.add("newPassword: required");
        }
        if (!missing.isEmpty()) {
            throw new ApiException(400, "validation_failed", "The request is not valid", missing);
        }
        auth.changePassword(session, current, next, client());
        return Responses.json(state(session));
    }

    private JsonObjectBuilder state(Session session) {
        return Json.createObjectBuilder()
                .add("authenticated", true)
                .add("username", USERNAME)
                .add("passwordChangeRequired", auth.mustChangePassword())
                .add("csrfToken", session.csrfToken());
    }

    /**
     * The session the {@link AuthFilter} found. JAX-RS request properties are servlet request
     * attributes in a servlet container (CXF does not inject {@code ContainerRequestContext} into
     * resource fields).
     */
    private Session currentSession() {
        Object session = servletRequest == null ? null : servletRequest.getAttribute(AuthFilter.SESSION_PROPERTY);
        return session instanceof Session value ? value : null;
    }

    /** The address of the TCP peer. Forwarding headers are not trusted: anyone can send them. */
    private String client() {
        return servletRequest == null ? "unknown" : proxies.client(servletRequest);
    }

    /**
     * {@code Secure} only for HTTPS (directly or via a trusted proxy): Inkboard is normally used over
     * plain HTTP on the LAN, where browsers would drop a Secure cookie and login would silently fail.
     */
    private boolean secure() {
        return servletRequest != null && proxies.secure(servletRequest);
    }
}
