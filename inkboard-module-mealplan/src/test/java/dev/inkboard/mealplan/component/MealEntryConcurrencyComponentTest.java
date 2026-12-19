package dev.inkboard.mealplan.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealEntryRepository;
import dev.inkboard.mealplan.domain.MealPlanService;
import dev.inkboard.mealplan.testsupport.MealPlanComponentTestBase;
import dev.inkboard.mealplan.testsupport.TxRunner;
import dev.inkboard.spi.db.Jdbc;
import jakarta.inject.Inject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * {@code insertIfAbsent} and the upsert under truly concurrent transactions on the real PostgreSQL database:
 * several threads write the same date and slot at the same moment, each in its own JTA transaction
 * that stays open a little after the write (so the others run into the uncommitted row).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class MealEntryConcurrencyComponentTest extends MealPlanComponentTestBase {

    private static final int THREADS = 8;

    @Inject
    private MealEntryRepository entries;

    @Inject
    private MealPlanService plan;

    @Inject
    private TxRunner tx;

    @Inject
    private Jdbc jdbc;

    @Test
    void concurrentInsertIfAbsentInsertsExactlyOnceAndNeverOverwrites() throws Exception {
        LocalDate day = LocalDate.of(2026, 3, 2);
        List<Boolean> results = concurrently(i -> () -> tx.inNewTransaction(() -> {
            boolean inserted = entries.insertIfAbsent(MealEntry.of(day, "dinner", "Gericht " + i));
            pause(150); // keep the transaction open: the other threads meet the uncommitted row
            return inserted;
        }));

        assertThat(results).filteredOn(Boolean::booleanValue).hasSize(1);
        int winner = results.indexOf(Boolean.TRUE);
        assertThat(rows(day, "dinner")).containsExactly("Gericht " + winner);
    }

    @Test
    void anInsertIfAbsentThatLostTheRaceLeavesItsTransactionUsable() throws Exception {
        LocalDate day = LocalDate.of(2026, 3, 3);
        tx.run(() -> entries.insertIfAbsent(MealEntry.of(day, "lunch", "zuerst")));

        // in one transaction: a refused insert, then further writes, all committed together
        tx.run(() -> {
            assertThat(entries.insertIfAbsent(MealEntry.of(day, "lunch", "später"))).isFalse();
            assertThat(entries.insertIfAbsent(MealEntry.of(day, "dinner", "Abend"))).isTrue();
        });

        assertThat(rows(day, "lunch")).containsExactly("zuerst");
        assertThat(rows(day, "dinner")).containsExactly("Abend");
    }

    @Test
    void concurrentSavesOfTheSameNewEntryAllSucceedAndLeaveOneRow() throws Exception {
        LocalDate day = LocalDate.of(2026, 3, 4);
        List<String> saved = concurrently(i -> () -> tx.inNewTransaction(() -> {
            plan.save(day, "breakfast", "Müsli " + i, null);
            pause(100);
            return "Müsli " + i;
        }));

        assertThat(saved).hasSize(THREADS);
        List<String> stored = rows(day, "breakfast");
        assertThat(stored).hasSize(1);
        assertThat(saved).contains(stored.get(0));
    }

    private List<String> rows(LocalDate day, String slot) {
        return jdbc.query("SELECT meal_text FROM mealplan_entry WHERE entry_date = ? AND slot_id = ?",
                row -> row.getString(1), day, slot);
    }

    private interface TaskFactory<T> {
        Callable<T> task(int index);
    }

    private static <T> List<T> concurrently(TaskFactory<T> factory) throws Exception {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                Callable<T> task = factory.task(i);
                futures.add(pool.submit(() -> {
                    Thread.currentThread().setContextClassLoader(loader);
                    start.await(10, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
