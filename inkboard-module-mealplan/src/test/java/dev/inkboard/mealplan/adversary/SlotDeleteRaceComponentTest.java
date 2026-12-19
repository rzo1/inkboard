package dev.inkboard.mealplan.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.mealplan.domain.LocalizedName;
import dev.inkboard.mealplan.domain.MealPlanService;
import dev.inkboard.mealplan.domain.MealSlotExistsException;
import dev.inkboard.mealplan.domain.MealSlotInUseException;
import dev.inkboard.mealplan.domain.MealSlotService;
import dev.inkboard.mealplan.testsupport.MealPlanComponentTestBase;
import dev.inkboard.mealplan.testsupport.TxRunner;
import dev.inkboard.spi.db.Jdbc;
import jakarta.inject.Inject;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Adversary M4 round 1 (MINOR, fixed: runs by default): deleting a slot while another request saves the first entry of that slot.
 *
 * <p>{@code MealSlotService.delete} checks {@code countBySlot} (READ COMMITTED: the uncommitted entry
 * of the other transaction is invisible) and then removes the slot. The documented contract
 * ({@code JpaMealSlotRepository.delete}: "a concurrently added entry then fails this
 * request") is that one of the two requests fails cleanly and the foreign key keeps the data
 * consistent; a slot with entries is answered 409 {@code slot_in_use}.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class SlotDeleteRaceComponentTest extends MealPlanComponentTestBase {

    @Inject
    private MealSlotService slots;

    @Inject
    private MealPlanService plan;

    @Inject
    private TxRunner tx;

    @Inject
    private Jdbc jdbc;

    /**
     * MINOR. Invariant: no entry may ever reference a slot that does not exist. Observed on H2 (until M6c):
     * both transactions committed and the entry was orphaned, because H2 did not lock the parent row for the
     * FK check; M4 then locked the slot row in the application. Since M6c (PostgreSQL) the foreign key alone
     * keeps the invariant: the entry's FK check locks the slot row ({@code FOR KEY SHARE}), so the slot's
     * DELETE waits for the save and then fails with 23503 (answered as {@code slot_in_use}).
     */
    @Test
    void minorASlotDeletedWhileItsFirstEntryIsSavedNeverLeavesAnOrphanEntry() throws Exception {
        Race race = race("race-a", LocalDate.of(2026, 5, 4));

        assertThat(orphans()).as("entries whose slot no longer exists (delete: %s, save: %s)",
                race.deleteFailure, race.saveFailure).isZero();
        assertThat(race.deleteFailure == null && race.saveFailure == null)
                .as("both the delete and the save succeeded").isFalse();
    }

    /**
     * MINOR: if the delete loses the race, the user should get the documented 409 {@code slot_in_use}
     * ({@link MealSlotInUseException}), not a raw persistence/rollback exception (core's catch-all: 500).
     */
    @Test
    void minorALostDeleteRaceIsReportedAsSlotInUse() throws Exception {
        Race race = race("race-b", LocalDate.of(2026, 5, 5));

        if (race.deleteFailure != null) {
            assertThat(race.deleteFailure).isInstanceOf(MealSlotInUseException.class);
        }
    }

    /**
     * Whole-codebase review 2026-12-07 (MINOR): two phones add the same slot ("Snack") at the same time. Both pass
     * the service's "taken" check (the other insert is not committed); the second must be answered 409
     * {@code slot_exists} ({@link MealSlotExistsException}), not a rollback exception at commit (500).
     */
    @Test
    void aConcurrentCreateOfTheSameSlotIsSlotExists() throws Exception {
        CountDownLatch created = new CountDownLatch(1);
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> first = pool.submit(() -> {
                Thread.currentThread().setContextClassLoader(loader);
                tx.run(() -> {
                    slots.create(null, LocalizedName.of("Snack", null), true);
                    created.countDown();
                    pause(800); // the slot is written but not committed yet
                });
            });
            assertThat(created.await(20, TimeUnit.SECONDS)).isTrue();
            Throwable second = catchThrowable(() -> slots.create(null, LocalizedName.of("Snack", null), true));
            first.get(30, TimeUnit.SECONDS);

            assertThat(second).isInstanceOf(MealSlotExistsException.class);
            assertThat(jdbc.queryOne("SELECT COUNT(*) FROM mealplan_slot WHERE id = 'snack'", row -> row.getLong(1)))
                    .contains(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    private record Race(Throwable deleteFailure, Throwable saveFailure) {
    }

    private Race race(String slotId, LocalDate day) throws Exception {
        slots.create(slotId, LocalizedName.of("Rennen " + slotId, null), true);
        CountDownLatch saved = new CountDownLatch(1);
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> save = pool.submit(() -> {
                Thread.currentThread().setContextClassLoader(loader);
                tx.run(() -> {
                    plan.save(day, slotId, "Linsensuppe", null);
                    saved.countDown();
                    pause(800); // the entry is written but not committed yet
                });
            });
            assertThat(saved.await(20, TimeUnit.SECONDS)).isTrue();
            Throwable deleteFailure = catchThrowable(() -> slots.delete(slotId));
            Throwable saveFailure = catchThrowable(() -> save.get(30, TimeUnit.SECONDS));
            return new Race(deleteFailure, saveFailure);
        } finally {
            pool.shutdownNow();
        }
    }

    private long orphans() {
        return jdbc.queryOne("SELECT COUNT(*) FROM mealplan_entry e WHERE NOT EXISTS "
                + "(SELECT 1 FROM mealplan_slot s WHERE s.id = e.slot_id)", row -> row.getLong(1)).orElse(0L);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
