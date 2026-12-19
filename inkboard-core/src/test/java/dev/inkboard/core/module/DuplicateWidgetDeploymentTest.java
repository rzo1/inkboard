package dev.inkboard.core.module;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.testsupport.CapturingAppender;
import dev.inkboard.core.testsupport.FixtureModule;
import dev.inkboard.core.testsupport.FixtureWidgets;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Properties;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.testing.ApplicationComposers;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.jupiter.api.Test;

/**
 * Two widget types with the same id: the {@link InkboardExtension} reports a deployment problem,
 * so CDI and with it the deployment fail. Started by hand with {@link ApplicationComposers}
 * because the JUnit extension cannot expect a failing deployment.
 */
class DuplicateWidgetDeploymentTest {

    @Test
    void aDuplicateWidgetIdFailsTheDeployment() throws Exception {
        ApplicationComposers composers = new ApplicationComposers(DuplicateApp.class);
        Throwable failure;
        String log;
        try (CapturingAppender appender = CapturingAppender.attach()) {
            try {
                failure = catchThrowable(() -> composers.before(new DuplicateApp()));
            } finally {
                composers.after();
            }
            StringBuilder all = new StringBuilder();
            appender.entries().forEach(entry -> all.append(entry.message()).append('\n'));
            appender.thrown().forEach(thrown -> all.append(messages(thrown)));
            log = all.toString();
        }

        // OWB fails the deployment and logs the problems the observers reported
        assertThat(messages(failure)).contains("WebBeansDeploymentException",
                "errors that are added by AfterDeploymentValidation");
        assertThat(log).contains("Inkboard module check failed: Duplicate widget type id 'fixture.hello'");
    }

    private static String messages(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            all.append(t).append('\n');
            for (Throwable suppressed : t.getSuppressed()) {
                all.append(suppressed).append('\n');
            }
        }
        return all.toString();
    }

    /** Same id as {@link FixtureWidgets.Hello}. */
    @ApplicationScoped
    public static class SecondHello extends FixtureWidgets.Hello {
    }

    public static class DuplicateApp {

        @Module
        @Classes(cdi = true, value = {CoreModule.class, FixtureModule.class, FixtureWidgets.Hello.class,
                SecondHello.class})
        public WebApp app() {
            return new WebApp().contextRoot("duplicate");
        }

        @Configuration
        public Properties configuration() {
            Properties p = new Properties();
            p.setProperty("openejb.log.factory", "log4j2");
            return p;
        }
    }
}
