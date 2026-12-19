package dev.inkboard.core.about;

import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.core.web.Responses;
import dev.inkboard.spi.InkboardModule;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.servlet.ServletContext;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import java.util.Locale;

/**
 * The "Über" page of the admin UI.
 * <ul>
 *   <li>{@code GET /api/admin/about}: {@code {version, java, server, modules: [id…], licenses: [id…]}}.</li>
 *   <li>{@code GET /api/admin/about/licenses/{id}}: the text of {@code third-party} (THIRD_PARTY.md),
 *       {@code license} (LICENSE) or {@code notice} (NOTICE) as {@code text/plain; charset=UTF-8}; 404 otherwise.</li>
 * </ul>
 * Admin session required like everything under {@code /api/admin}.
 */
@Path("/admin/about")
public class AboutResource {

    @Inject
    private ModuleRegistry registry;

    @Context
    private ServletContext servletContext;

    @GET
    public Response about() {
        JsonArrayBuilder modules = Json.createArrayBuilder();
        for (InkboardModule module : registry.modules()) {
            modules.add(module.id());
        }
        JsonArrayBuilder licenses = Json.createArrayBuilder();
        AboutInfo.DOCUMENTS.keySet().stream().sorted()
                .filter(id -> AboutInfo.document(id).isPresent()).forEach(licenses::add);
        String server = servletContext == null ? null : servletContext.getServerInfo();
        var json = Json.createObjectBuilder()
                .add("version", AboutInfo.version())
                .add("java", Runtime.version().toString())
                .add("modules", modules)
                .add("licenses", licenses);
        if (server == null) {
            json.addNull("server");
        } else {
            json.add("server", server);
        }
        return Responses.json(json);
    }

    @GET
    @Path("/licenses/{id}")
    public Response license(@PathParam("id") String id) {
        String text = AboutInfo.document(id == null ? null : id.toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ApiException(404, "not_found", "Unknown license document"));
        return Response.ok(text, "text/plain; charset=UTF-8")
                .header("Cache-Control", Responses.NO_STORE)
                .build();
    }
}
