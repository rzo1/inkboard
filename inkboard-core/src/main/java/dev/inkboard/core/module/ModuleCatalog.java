package dev.inkboard.core.module;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import dev.inkboard.spi.WidgetType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Immutable result of module discovery: the modules, and the widget types by id and by module.
 * Built and checked by {@link #build}; pure logic, no CDI.
 */
public final class ModuleCatalog {

    /** Plain relative classpath folders only: no scheme prefix, no "..", no wildcards. */
    static final Pattern LOCATION = Pattern.compile("[A-Za-z0-9_]+(/[A-Za-z0-9_]+)*");

    /** Widget type id: {@code <module id>.<name>}. */
    private static final Pattern WIDGET_ID = Pattern.compile("([a-z][a-z0-9_]{0,31})\\.([a-z][a-z0-9_-]{0,63})");

    private final Map<String, InkboardModule> modules;
    private final Map<String, WidgetType> widgetTypes;
    private final Map<String, List<WidgetType>> widgetTypesByModule;

    private ModuleCatalog(Map<String, InkboardModule> modules, Map<String, WidgetType> widgetTypes,
            Map<String, List<WidgetType>> widgetTypesByModule) {
        this.modules = modules;
        this.widgetTypes = widgetTypes;
        this.widgetTypesByModule = widgetTypesByModule;
    }

    /** The outcome of {@link #build}: the catalog of everything that is valid, and what is wrong. */
    public record Result(ModuleCatalog catalog, List<String> problems) {
    }

    /**
     * @param locationExists tells whether a migration location is on the classpath
     * @return the catalog and the list of problems; a deployment with problems must fail
     */
    public static Result build(Collection<? extends InkboardModule> modules, Collection<? extends WidgetType> widgets,
            Predicate<String> locationExists) {
        List<String> problems = new ArrayList<>();
        Map<String, InkboardModule> byId = new TreeMap<>(Comparator
                .comparing((String id) -> !"core".equals(id)).thenComparing(Comparator.naturalOrder()));
        Map<String, String> locations = new LinkedHashMap<>();
        for (InkboardModule module : modules) {
            String id = module.id();
            String type = describe(module);
            if (!ModuleIds.isValid(id)) {
                problems.add("Module " + type + " has an invalid id '" + id + "' (expected [a-z][a-z0-9_]{0,31})");
                continue;
            }
            InkboardModule other = byId.putIfAbsent(id, module);
            if (other != null) {
                problems.add("Duplicate module id '" + id + "': " + describe(other) + " and " + type);
                continue;
            }
            String location = module.migrationLocation();
            if (location == null) {
                continue;
            }
            if (!LOCATION.matcher(location).matches()) {
                problems.add("Module '" + id + "' (" + type + ") has an invalid migration location '" + location
                        + "' (expected a classpath folder such as db/migration/" + id + ")");
            } else if (locations.putIfAbsent(location, id) != null) {
                problems.add("Migration location '" + location + "' is used by more than one module: '"
                        + locations.get(location) + "' and '" + id + "'");
            } else if (!locationExists.test(location)) {
                problems.add("Module '" + id + "' (" + type + ") names the migration location '" + location
                        + "', which is not on the classpath. Add the migrations or return null from"
                        + " migrationLocation()");
            }
        }

        Map<String, WidgetType> widgetsById = new TreeMap<>();
        for (WidgetType widget : widgets) {
            String id = widget.id();
            String type = describe(widget);
            var matcher = id == null ? null : WIDGET_ID.matcher(id);
            if (matcher == null || !matcher.matches()) {
                problems.add("Widget type " + type + " has an invalid id '" + id
                        + "' (expected <module id>.<name>, for example calendar.agenda)");
                continue;
            }
            if (!byId.containsKey(matcher.group(1))) {
                problems.add("Widget type '" + id + "' (" + type + ") does not belong to a module: there is no"
                        + " module with id '" + matcher.group(1) + "'");
                continue;
            }
            WidgetType other = widgetsById.putIfAbsent(id, widget);
            if (other != null) {
                problems.add("Duplicate widget type id '" + id + "': " + describe(other) + " and " + type);
            }
        }

        Map<String, List<WidgetType>> byModule = new LinkedHashMap<>();
        for (String moduleId : byId.keySet()) {
            byModule.put(moduleId, widgetsById.values().stream()
                    .filter(widget -> widget.id().startsWith(moduleId + "."))
                    .toList());
        }
        // insertion-ordered copies: core first, then alphabetical
        ModuleCatalog catalog = new ModuleCatalog(
                java.util.Collections.unmodifiableMap(new LinkedHashMap<>(byId)),
                java.util.Collections.unmodifiableMap(new LinkedHashMap<>(widgetsById)),
                java.util.Collections.unmodifiableMap(byModule));
        return new Result(catalog, List.copyOf(problems));
    }

    private static String describe(Object bean) {
        // CDI client proxies and EJB proxies are subclasses of the bean class
        Class<?> type = bean.getClass();
        while (type.getName().contains("$$") && type.getSuperclass() != null && type.getSuperclass() != Object.class) {
            type = type.getSuperclass();
        }
        return type.getName();
    }

    /** All modules, the core first, then by id. */
    public List<InkboardModule> modules() {
        return List.copyOf(modules.values());
    }

    public List<String> moduleIds() {
        return List.copyOf(modules.keySet());
    }

    public Optional<InkboardModule> module(String id) {
        return Optional.ofNullable(modules.get(id));
    }

    /** All widget types, ordered by id. */
    public List<WidgetType> widgetTypes() {
        return List.copyOf(widgetTypes.values());
    }

    public Optional<WidgetType> widgetType(String id) {
        return Optional.ofNullable(widgetTypes.get(id));
    }

    /** The widget types of one module, ordered by id; empty for an unknown module. */
    public List<WidgetType> widgetTypesOf(String moduleId) {
        return widgetTypesByModule.getOrDefault(moduleId, List.of());
    }

    /** The id of the module a widget type belongs to (the part before the first dot). */
    public static String moduleIdOf(String widgetTypeId) {
        int dot = widgetTypeId.indexOf('.');
        return dot < 0 ? widgetTypeId : widgetTypeId.substring(0, dot);
    }
}
