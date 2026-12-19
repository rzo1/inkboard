package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.component.DwdStub;
import dev.inkboard.weather.component.TestDoubles;
import dev.inkboard.weather.component.WeatherComponentBase;
import dev.inkboard.weather.service.WeatherScheduler;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Adversary M3 round 1: the weather scheduler around the network.
 * MINOR findings (fixed; no longer opt-in).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SchedulerM3AdversaryComponentTest extends WeatherComponentBase {

    private static final String LAUFFEN = "00000000-0000-4000-8000-0000000000aa";

    @Inject
    private WeatherScheduler scheduler;

    @Inject
    private BeanManager beans;

    @Override
    protected int[] schedulerSeconds() {
        return new int[] {3600, 3600};
    }

    /**
     * MINOR: every "refresh now" (POST /api/admin/weather/refresh, and every PUT/DELETE of a station override)
     * queues one more forced tick on the shared managed executor; nothing coalesces them. Ten clicks = ten
     * forced conditional requests per used station to DWD, and up to ten executor threads parked on the
     * scheduler monitor.
     */
    @Test
    @Order(1)
    void repeatedRefreshRequestsAreCoalesced() throws Exception {
        TestDoubles.targets(TestDoubles.target(LAUFFEN, "Lauffen", 49.07, 9.15));
        scheduler.tick(false);
        int before = STUB.kmzRequests();

        for (int i = 0; i < 10; i++) {
            scheduler.requestRefresh();
        }
        // let the queued forced ticks drain
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        int last = -1;
        while (System.nanoTime() < deadline) {
            Thread.sleep(500);
            int now = STUB.kmzRequests();
            if (now == last) {
                break;
            }
            last = now;
        }
        assertThat(STUB.kmzRequests() - before)
                .as("forced DWD requests caused by 10 quick refresh requests (expected coalesced to <= 2)")
                .isLessThanOrEqualTo(2);
    }

    /**
     * MINOR: {@code WeatherScheduler.stop()} (the {@code @PreDestroy}) is {@code synchronized} on the same monitor
     * that {@code tick} holds for the whole network round. While DWD stalls, shutdown/undeploy waits for the
     * HTTP deadline (30 s per used station, sequentially), longer than Docker's default 10 s stop grace period,
     * after which the JVM is killed and the database connections are not closed cleanly.
     */
    @Test
    @Order(2)
    void stopDoesNotWaitForAStalledTick() throws Exception {
        TestDoubles.advance(Duration.ofMinutes(61));
        STUB.mode(DwdStub.Mode.STALL_KMZ);
        CompletableFuture<Void> tick = CompletableFuture.runAsync(() -> scheduler.tick(true));
        try {
            assertThat(STUB.awaitStalled(10)).isTrue();
            Object instance = contextualInstance();
            Method stop = WeatherScheduler.class.getDeclaredMethod("stop");
            stop.setAccessible(true);
            CompletableFuture<Void> stopping = CompletableFuture.runAsync(() -> {
                try {
                    stop.invoke(instance);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            });
            long start = System.nanoTime();
            boolean done;
            try {
                stopping.get(3, TimeUnit.SECONDS);
                done = true;
            } catch (java.util.concurrent.TimeoutException e) {
                done = false;
            }
            assertThat(done).as("@PreDestroy stop() returned within 3 s while a DWD fetch stalls (waited %d ms)",
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isTrue();
        } finally {
            STUB.release();
            STUB.mode(DwdStub.Mode.OK);
            tick.get(40, TimeUnit.SECONDS);
        }
    }

    private Object contextualInstance() {
        @SuppressWarnings("unchecked")
        Bean<WeatherScheduler> bean = (Bean<WeatherScheduler>) beans.resolve(beans.getBeans(WeatherScheduler.class));
        return beans.getContext(ApplicationScoped.class).get(bean);
    }
}
