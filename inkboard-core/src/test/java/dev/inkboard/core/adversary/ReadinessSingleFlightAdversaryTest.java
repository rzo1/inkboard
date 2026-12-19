package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.db.DatabaseProbe;
import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.spi.db.Jdbc;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/**
 * Adversary M6c round 2 (MINOR): the readiness single-flight reports a <b>healthy</b> database as unreachable to
 * every concurrent caller.
 *
 * <p>{@code DatabaseProbe.check()} returns {@code Result(false, ..., "timeout")} whenever another probe is still
 * running, not only when a previous probe has already exceeded its 3 s deadline. Two {@code /health/ready} (or
 * {@code /health}) requests that overlap, e.g. the Docker healthcheck and a monitoring probe or a browser, make one
 * of them answer 503 although the database answered in milliseconds. Expected: a concurrent caller joins the
 * running probe (waits for its result within the same deadline); only a probe that already missed its deadline
 * short-circuits later callers.
 *
 * <p>Runs by default since the fix.
 */
class ReadinessSingleFlightAdversaryTest {

    @Test
    void twoOverlappingProbesOfAHealthyDatabaseBothReportReachable() throws Exception {
        CountDownLatch inQuery = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        // a healthy database: SELECT 1 answers in 300 ms (well inside the 3 s deadline)
        DataSource dataSource = proxy(DataSource.class, (p, m, a) -> switch (m.getName()) {
            case "getConnection" -> proxy(Connection.class, (c, cm, ca) -> switch (cm.getName()) {
                case "prepareStatement" -> proxy(PreparedStatement.class, (s, sm, sa) -> switch (sm.getName()) {
                    case "executeQuery" -> {
                        if (first.getAndSet(false)) {
                            inQuery.countDown();
                        }
                        Thread.sleep(300);
                        AtomicBoolean consumed = new AtomicBoolean();
                        yield proxy(ResultSet.class, (r, rm, ra) -> switch (rm.getName()) {
                            case "next" -> !consumed.getAndSet(true);
                            case "getInt" -> 1;
                            default -> null;
                        });
                    }
                    default -> null;
                });
                default -> null;
            });
            default -> null;
        });
        ModuleMigrator notMigrated = new ModuleMigrator() {
            @Override
            public boolean isMigrated() {
                return false; // keeps the probe at SELECT 1
            }
        };
        DatabaseProbe probe = new DatabaseProbe(new Jdbc(dataSource), notMigrated);
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            Callable<DatabaseProbe.Result> call = probe::check;
            Future<DatabaseProbe.Result> a = callers.submit(call);
            assertThat(inQuery.await(5, TimeUnit.SECONDS)).isTrue();
            Future<DatabaseProbe.Result> b = callers.submit(call);
            assertThat(a.get(10, TimeUnit.SECONDS).reachable()).as("first probe").isTrue();
            assertThat(b.get(10, TimeUnit.SECONDS).reachable())
                    .as("overlapping probe of the same healthy database (error: %s)", b.get().error()).isTrue();
        } finally {
            callers.shutdownNow();
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(ReadinessSingleFlightAdversaryTest.class.getClassLoader(),
                new Class<?>[] {type}, (self, method, args) -> {
                    if (method.getName().equals("close") || method.getName().equals("setQueryTimeout")) {
                        return null;
                    }
                    return handler.invoke(self, method, args);
                });
    }
}
