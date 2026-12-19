package dev.inkboard.core.module;

import dev.inkboard.core.web.Responses;
import dev.inkboard.spi.InkboardModule;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;

/**
 * {@code GET /api/admin/modules}: installed modules with their widget type ids. Its own root path
 * below {@code /admin}, which belongs to {@link dev.inkboard.core.auth.AuthResource}.
 */
@Path("/admin/modules")
public class ModuleResource {

    @Inject
    private ModuleRegistry registry;

    @GET
    public Response modules() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (InkboardModule module : registry.modules()) {
            JsonArrayBuilder widgets = Json.createArrayBuilder();
            registry.widgetTypesOf(module.id()).forEach(widget -> widgets.add(widget.id()));
            array.add(Json.createObjectBuilder().add("id", module.id()).add("widgetTypes", widgets));
        }
        return Responses.json(array.build());
    }
}
