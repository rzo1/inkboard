package dev.inkboard.core.module;

import dev.inkboard.core.web.Responses;
import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.WidgetType;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObjectBuilder;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * {@code GET /api/admin/widget-types}: the widget palette of the layout editor, shape of the
 * frontend API contract ({@code id, module, name, minSize, defaultSize, configSchema.fields}),
 * sorted by module (core first), then by name.
 */
@Path("/admin/widget-types")
public class WidgetTypeResource {

    @Inject
    private ModuleRegistry registry;

    @GET
    public Response widgetTypes() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (InkboardModule module : registry.modules()) {
            List<WidgetType> types = new ArrayList<>(registry.widgetTypesOf(module.id()));
            types.sort(Comparator.comparing((WidgetType type) -> type.name().get(Locale.GERMAN))
                    .thenComparing(WidgetType::id));
            types.forEach(type -> array.add(json(module.id(), type)));
        }
        return Responses.json(array.build());
    }

    static JsonObjectBuilder json(String moduleId, WidgetType widget) {
        return Json.createObjectBuilder()
                .add("id", widget.id())
                .add("module", moduleId)
                .add("name", widget.name().toJson())
                .add("minSize", size(widget.minSize().w(), widget.minSize().h()))
                .add("defaultSize", size(widget.defaultSize().w(), widget.defaultSize().h()))
                .add("configSchema", widget.configSchema().toJson());
    }

    private static JsonObjectBuilder size(int w, int h) {
        return Json.createObjectBuilder().add("w", w).add("h", h);
    }
}
