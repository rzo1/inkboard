package dev.inkboard.core.module;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.WidgetType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Optional;

/**
 * The modules and widget types of this installation, as found and checked by
 * {@link InkboardExtension} at deployment. Immutable.
 */
@ApplicationScoped
public class ModuleRegistry {

    private ModuleCatalog catalog;

    /** For the CDI client proxy only. */
    protected ModuleRegistry() {
    }

    @Inject
    public ModuleRegistry(InkboardExtension extension) {
        this.catalog = extension.catalog();
    }

    /** For tests without CDI. */
    public ModuleRegistry(ModuleCatalog catalog) {
        this.catalog = catalog;
    }

    /** All modules, the core first, then by id. */
    public List<InkboardModule> modules() {
        return catalog.modules();
    }

    public List<String> moduleIds() {
        return catalog.moduleIds();
    }

    public Optional<InkboardModule> module(String id) {
        return catalog.module(id);
    }

    /** All widget types, ordered by id. */
    public List<WidgetType> widgetTypes() {
        return catalog.widgetTypes();
    }

    public Optional<WidgetType> widgetType(String id) {
        return catalog.widgetType(id);
    }

    /** The widget types of one module, ordered by id. */
    public List<WidgetType> widgetTypesOf(String moduleId) {
        return catalog.widgetTypesOf(moduleId);
    }
}
