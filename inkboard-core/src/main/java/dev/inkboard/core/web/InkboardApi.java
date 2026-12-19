package dev.inkboard.core.web;

import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.core.Application;

/**
 * The Jakarta REST application of Inkboard: everything is served under {@code /api}.
 *
 * <ul>
 *   <li>{@code /api/targets/{id}/image.png}: the Kindle endpoint, protected by the target's token.</li>
 *   <li>{@code /api/admin/session}, {@code login}, {@code logout}, {@code password}: login and session.</li>
 *   <li>{@code /api/admin/...}: the admin API of the core and of the modules; needs a session.</li>
 * </ul>
 *
 * <p>No classes are listed on purpose: TomEE then registers every {@code @Path} resource and
 * {@code @Provider} it finds in the web application, including those in the module jars of
 * {@code WEB-INF/lib}, so a module only has to contain its resource classes. Protection does not
 * depend on registration order: {@link dev.inkboard.core.auth.AuthFilter} refuses everything under
 * {@code /api} that is not explicitly public.
 *
 * <p>MicroProfile Health stays at {@code /health} (served by TomEE outside this application).
 */
@ApplicationPath("/api")
public class InkboardApi extends Application {
}
