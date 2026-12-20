package dev.inkboard.core.auth;

import dev.inkboard.core.auth.SessionRegistry.Session;
import dev.inkboard.core.web.Responses;
import jakarta.annotation.Priority;
import jakarta.enterprise.inject.spi.CDI;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.core.Cookie;
import jakarta.ws.rs.ext.Provider;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Guards everything under {@code /api}. Default is "refuse": a request passes only if one of the
 * rules below allows it, so a resource that a module adds is protected without doing anything.
 *
 * <ol>
 *   <li>{@code GET /api/targets/{id}/image.png}: public, the resource checks the target's token.</li>
 *   <li>{@code /api/admin/login}, {@code /api/admin/session}, {@code /api/admin/logout}: no session needed.</li>
 *   <li>{@code /api/admin/password}: needs a session; allowed while the password must be changed.</li>
 *   <li>Everything else: needs a session (401 {@code unauthorized}) whose password has been changed
 *       (403 {@code password_change_required} otherwise).</li>
 * </ol>
 * Mutating requests (everything except GET, HEAD, OPTIONS) additionally need the header
 * {@value #CSRF_HEADER}: with a session it must carry the session's CSRF token; without a session
 * (login) any non-empty value is enough (403 {@code csrf_invalid} otherwise), because a cross-site form or image cannot set a custom
 * header at all. The session cookie is {@code SameSite=Strict} on top of that.
 *
 * <p>Runs before resource matching, so the answer for a request without a session does not reveal
 * which admin resources exist.
 */
@Provider
@PreMatching
@Priority(Priorities.AUTHENTICATION - 500)
public class AuthFilter implements ContainerRequestFilter, ContainerResponseFilter {

    private static final org.apache.logging.log4j.Logger LOG =
            org.apache.logging.log4j.LogManager.getLogger(AuthFilter.class);

    public static final String CSRF_HEADER = "X-CSRF-Token";

    /** Request property that holds the {@link Session} of an authenticated request. */
    public static final String SESSION_PROPERTY = "inkboard.session";

    private static final Pattern KINDLE_IMAGE = Pattern.compile("targets/[A-Za-z0-9-]{1,64}/image\\.png");
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final Set<String> NO_SESSION_NEEDED = Set.of("admin/login", "admin/session", "admin/logout");
    /** What a session may do while the bootstrap password is still active. */
    private static final Set<String> BEFORE_PASSWORD_CHANGE = Set.of("admin/session", "admin/login", "admin/password", "admin/logout");

    /**
     * Looked up, not injected: CXF instantiates discovered providers itself, and in a bean archive
     * with {@code bean-discovery-mode="annotated"} a provider without a bean-defining annotation
     * gets no CDI injection (the field stayed null). A CDI-scoped provider would be proxied, and
     * CXF reads {@code @PreMatching}/{@code @Priority} from the class it gets, so the lookup is the
     * robust choice.
     */
    private volatile AuthService auth;

    private AuthService auth() {
        AuthService service = auth;
        if (service == null) {
            service = CDI.current().select(AuthService.class).get();
            auth = service;
        }
        return service;
    }

    @Override
    public void filter(ContainerRequestContext request) {
        if (!isInkboardApi(request)) {
            return;
        }
        String path = request.getUriInfo().getPath(false);
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        String method = request.getMethod();
        if (request.getUriInfo().getQueryParameters(true).keySet().stream()
                .anyMatch(name -> "_wadl".equalsIgnoreCase(name.strip()))) {
            // CXF would answer with a generated description of the whole API
            request.abortWith(Responses.error(404, "not_found", "HTTP 404"));
            return;
        }
        if (!dev.inkboard.core.InkboardStartup.isStarted()) {
            // the database was not reachable at startup and the migrations are still being retried
            request.abortWith(Responses.error(503, "starting", "Inkboard is starting, please retry", java.util.List.of())
                    .header("Retry-After", 5).build());
            return;
        }
        if ("GET".equals(method) && KINDLE_IMAGE.matcher(path).matches()) {
            return;
        }

        String cookie = sessionCookieValue(request);
        Optional<Session> session = cookie == null ? Optional.empty() : auth().session(cookie);
        boolean mutating = !SAFE_METHODS.contains(method);
        String csrf = request.getHeaderString(CSRF_HEADER);

        if (session.isEmpty()) {
            if (!NO_SESSION_NEEDED.contains(path)) {
                request.abortWith(Responses.error(401, "unauthorized", "Login required"));
                return;
            }
            if (mutating && (csrf == null || csrf.isBlank())) {
                request.abortWith(Responses.error(403, "csrf_invalid", "Missing header " + CSRF_HEADER));
            }
            return;
        }

        if (mutating && !PasswordHasher.constantTimeEquals(csrf, session.get().csrfToken())) {
            request.abortWith(Responses.error(403, "csrf_invalid", "Missing or wrong header " + CSRF_HEADER));
            return;
        }
        request.setProperty(SESSION_PROPERTY, session.get());
        if (!BEFORE_PASSWORD_CHANGE.contains(path) && auth().mustChangePassword()) {
            request.abortWith(Responses.error(403, "password_change_required",
                    "The bootstrap password must be changed first"));
        }
    }

    /**
     * TomEE applies discovered {@code @Provider} classes to every JAX-RS application of the web
     * application, also to its own MicroProfile Health application at {@code /health}. This filter
     * only guards Inkboard's application ({@link dev.inkboard.core.web.InkboardApi}, base path
     * {@code /api}); health stays public.
     */
    static boolean isInkboardApi(ContainerRequestContext request) {
        String base = request.getUriInfo().getBaseUri().getRawPath();
        return base != null && (base.endsWith("/api/") || base.endsWith("/api"));
    }

    /** Nothing of the API may be cached by browsers or proxies. */
    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        if (isInkboardApi(request) && !response.getHeaders().containsKey("Cache-Control")) {
            response.getHeaders().putSingle("Cache-Control", Responses.NO_STORE);
        }
    }

    /**
     * The value of the session cookie, or {@code null}. A Cookie header the JAX-RS runtime cannot parse (e.g.
     * {@code Cookie: ,;;} from some client) is not a server error: it is read leniently, so a malformed third-party
     * cookie neither logs the admin out nor fills the log with ERROR stack traces (debug only).
     */
    static String sessionCookieValue(ContainerRequestContext request) {
        try {
            Cookie cookie = request.getCookies().get(SessionCookie.NAME);
            return cookie == null ? null : cookie.getValue();
        } catch (IllegalArgumentException e) {
            LOG.debug("Malformed Cookie header, read leniently"); // no message: it quotes the header
            return sessionCookieValue(request.getHeaders().get(jakarta.ws.rs.core.HttpHeaders.COOKIE));
        }
    }

    /** Lenient parse of raw Cookie headers: the first {@code inkboard_session=value} pair (quotes stripped). */
    static String sessionCookieValue(java.util.List<String> headers) {
        if (headers == null) {
            return null;
        }
        for (String header : headers) {
            if (header == null) {
                continue;
            }
            for (String part : header.split("[;,]")) {
                int eq = part.indexOf('=');
                if (eq <= 0 || !part.substring(0, eq).trim().equals(SessionCookie.NAME)) {
                    continue;
                }
                String value = part.substring(eq + 1).trim();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }
}
