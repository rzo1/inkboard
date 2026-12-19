package dev.inkboard.transit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.InkboardStarted;
import dev.inkboard.testsupport.TestPostgres;
import dev.inkboard.transit.config.CommuteService;
import dev.inkboard.transit.config.ProviderService;
import dev.inkboard.transit.runtime.TransitHttp;
import dev.inkboard.transit.runtime.TransitRuntime;
import dev.inkboard.transit.testsupport.TransitDoubles;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.Properties;
import java.util.concurrent.ScheduledFuture;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.JaxbPersistenceFactory;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * {@link InkboardStarted} may be fired more than once per deployment (the core retries the start after a transient
 * database failure in any observer and fires the event to all observers again): the transit runtime schedules its
 * prefetch tick exactly once.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class TransitStartComponentTest {

    @Module
    @Classes(cdi = true, value = {
            TransitModule.class, ProviderService.class, CommuteService.class, TransitHttp.class,
            TransitRuntime.class, TransitDoubles.Infrastructure.class, TransitDoubles.TestClock.class,
            TransitDoubles.FakeCipher.class, TransitDoubles.RecordingStatus.class, TransitDoubles.Persons.class,
            TransitDoubles.Layouts.class})
    public WebApp app() {
        return new WebApp().contextRoot("transit-start");
    }

    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                TransitModule.class.getResource("/META-INF/persistence.xml"));
    }

    @Configuration
    public Properties configuration() {
        return TestPostgres.database(getClass()).openEjbProperties();
    }

    @Inject
    private TransitDoubles.Infrastructure infrastructure;
    @Inject
    private TransitRuntime runtime;
    @Inject
    private Event<InkboardStarted> started;

    @Test
    void aRepeatedStartedEventSchedulesNoSecondPrefetch() {
        infrastructure.migrate();
        assertThat((Object) runtime.scheduledTick()).as("nothing before the start").isNull();

        started.fire(new InkboardStarted(Instant.now()));
        ScheduledFuture<?> first = runtime.scheduledTick();
        assertThat((Object) first).isNotNull();
        assertThat(first.isCancelled()).isFalse();

        started.fire(new InkboardStarted(Instant.now()));
        started.fire(new InkboardStarted(Instant.now()));
        assertThat((Object) runtime.scheduledTick()).as("the retry keeps the one tick").isSameAs(first);
        assertThat(first.isCancelled()).isFalse();
    }
}
