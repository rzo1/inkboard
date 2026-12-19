package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.InkboardStartup;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.FlakyStartedObserver;
import java.util.Properties;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * A module's {@code InkboardStarted} observer that hits a restarting database (57P01) does not end the start: the
 * core retries in the background and fires the event again; observers are idempotent by contract (M6c round 3).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class StartedObserverTransientFailureComponentTest extends ComponentTestBase {

    @Override
    public Properties configuration() {
        // runs right before this class's deployment: the observer's first call fails with 57P01
        FlakyStartedObserver.CALLS.set(0);
        FlakyStartedObserver.SUCCEEDED.set(0);
        FlakyStartedObserver.ARMED.set(true);
        return super.configuration();
    }

    @Test
    void aTransientFailureInAnObserverIsRetriedInsteadOfEndingTheStart() throws Exception {
        // the deployment itself did not fail (the test runs); the retry follows after about 1 s
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (!InkboardStartup.isStarted() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(InkboardStartup.isStarted()).as("started after the retry").isTrue();
        assertThat(FlakyStartedObserver.CALLS.get()).as("fired again after the 57P01").isEqualTo(2);
        assertThat(FlakyStartedObserver.SUCCEEDED.get()).isEqualTo(1);
        assertThat(FlakyStartedObserver.ARMED.get()).isFalse();
    }
}
