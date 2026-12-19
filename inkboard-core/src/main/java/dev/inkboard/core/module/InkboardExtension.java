package dev.inkboard.core.module;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.WidgetType;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.spi.AfterDeploymentValidation;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.DeploymentException;
import jakarta.enterprise.inject.spi.Extension;
import jakarta.enterprise.inject.spi.ProcessBean;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * CDI portable extension that registers and checks the modules of the application: every bean of
 * type {@link InkboardModule} and every bean of type {@link WidgetType} found in the deployment.
 * A widget type belongs to the module whose id is the prefix of its id ({@code calendar.agenda}
 * belongs to {@code calendar}).
 *
 * <p>Anything inconsistent (duplicate ids, a widget type without a module, a migration location
 * that is not on the classpath) is reported as a deployment problem, so the application does not
 * start. The result is published as {@link ModuleRegistry}. No database work happens here; the
 * migrations run later from the startup observer.
 *
 * <p>Registered in {@code META-INF/services/jakarta.enterprise.inject.spi.Extension}.
 */
public class InkboardExtension implements Extension {

    private final Set<Bean<?>> moduleBeans = new LinkedHashSet<>();
    private final Set<Bean<?>> widgetBeans = new LinkedHashSet<>();
    private volatile ModuleCatalog catalog;

    void collect(@Observes ProcessBean<?> event) {
        Bean<?> bean = event.getBean();
        if (bean.getTypes().contains(InkboardModule.class)) {
            moduleBeans.add(bean);
        }
        if (bean.getTypes().contains(WidgetType.class)) {
            widgetBeans.add(bean);
        }
    }

    void validate(@Observes AfterDeploymentValidation event, BeanManager beanManager) {
        List<InkboardModule> modules = new ArrayList<>();
        List<WidgetType> widgets = new ArrayList<>();
        try {
            for (Bean<?> bean : moduleBeans) {
                modules.add(instance(beanManager, bean, InkboardModule.class));
            }
            for (Bean<?> bean : widgetBeans) {
                widgets.add(instance(beanManager, bean, WidgetType.class));
            }
        } catch (RuntimeException e) {
            event.addDeploymentProblem(new DeploymentException(
                    "Inkboard modules cannot be instantiated: " + e, e));
            return;
        }
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        ModuleCatalog.Result result = ModuleCatalog.build(modules, widgets, location -> {
            try {
                return loader.getResources(location).hasMoreElements();
            } catch (IOException e) {
                return false;
            }
        });
        for (String problem : result.problems()) {
            event.addDeploymentProblem(new DeploymentException("Inkboard module check failed: " + problem));
        }
        catalog = result.catalog();
    }

    private static <T> T instance(BeanManager beanManager, Bean<?> bean, Class<T> type) {
        return type.cast(beanManager.getReference(bean, type, beanManager.createCreationalContext(bean)));
    }

    /** The checked catalog; available once the deployment was validated. */
    ModuleCatalog catalog() {
        ModuleCatalog current = catalog;
        if (current == null) {
            throw new IllegalStateException("Module discovery has not finished yet");
        }
        return current;
    }
}
