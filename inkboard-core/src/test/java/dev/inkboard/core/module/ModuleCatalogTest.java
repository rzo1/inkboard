package dev.inkboard.core.module;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.testsupport.FixtureWidgets;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.WidgetType;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModuleCatalogTest {

    @Test
    void coreComesFirstAndWidgetsAreAssignedByTheirPrefix() {
        ModuleCatalog.Result result = ModuleCatalog.build(
                List.of(module("weather", null), new CoreModule(), module("fixture", "db/migration/fixture")),
                List.of(new TextWidget(), new FixtureWidgets.Hello(), new ClockWidget()), location -> true);

        assertThat(result.problems()).isEmpty();
        ModuleCatalog catalog = result.catalog();
        assertThat(catalog.moduleIds()).containsExactly("core", "fixture", "weather");
        assertThat(catalog.widgetTypesOf("core")).extracting(WidgetType::id).containsExactly("core.clock", "core.text");
        assertThat(catalog.widgetTypesOf("fixture")).extracting(WidgetType::id).containsExactly("fixture.hello");
        assertThat(catalog.widgetTypesOf("weather")).isEmpty();
        assertThat(catalog.widgetType("core.text")).isPresent();
        assertThat(catalog.widgetType("core.nope")).isEmpty();
        assertThat(ModuleCatalog.moduleIdOf("calendar.agenda")).isEqualTo("calendar");
        // immutable
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> catalog.modules().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void everyDefinitionProblemIsCollected() {
        ModuleCatalog.Result result = ModuleCatalog.build(
                List.of(new CoreModule(), new CoreModule(), module("Bad-Id", null), module("one", "db/migration/x"),
                        module("two", "db/migration/x"), module("three", "../etc"), module("four", "db/missing")),
                List.of(new ClockWidget(), new ClockWidget(), widget("nomodule.widget"), widget("Bad")),
                location -> !location.equals("db/missing"));

        assertThat(String.join("\n", result.problems())).contains(
                "Duplicate module id 'core'",
                "invalid id 'Bad-Id'",
                "Migration location 'db/migration/x' is used by more than one module: 'one' and 'two'",
                "invalid migration location '../etc'",
                "names the migration location 'db/missing', which is not on the classpath",
                "Duplicate widget type id 'core.clock'",
                "Widget type 'nomodule.widget'",
                "does not belong to a module",
                "invalid id 'Bad'");
    }

    private static InkboardModule module(String id, String location) {
        return new InkboardModule() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public String migrationLocation() {
                return location;
            }
        };
    }

    private static WidgetType widget(String id) {
        return new FixtureWidgets.Hello() {
            @Override
            public String id() {
                return id;
            }
        };
    }
}
