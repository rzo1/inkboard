package dev.inkboard.mealplan.testsupport;

import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.persistence.JdbcMealEntryRepository;
import dev.inkboard.spi.db.Jdbc;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The production JDBC repository plus "another phone": right before {@code insertIfAbsent} of a chosen
 * key, an entry for that key is committed in a separate transaction (as if saved concurrently by
 * another request after "copy week" had read the target week). Used instead of the production bean
 * in the copy-week rollback test; it behaves exactly like it while no race is armed.
 */
@ApplicationScoped
public class RacingEntryRepository extends JdbcMealEntryRepository {

    private static final AtomicReference<MealEntry> RACE = new AtomicReference<>();

    @Inject
    private TxRunner tx;

    protected RacingEntryRepository() {
    }

    @Inject
    public RacingEntryRepository(Jdbc jdbc, Clock clock) {
        super(jdbc, clock);
    }

    /** The next {@code insertIfAbsent} of this entry's key first commits this entry elsewhere. */
    public static void arm(MealEntry fromOtherPhone) {
        RACE.set(fromOtherPhone);
    }

    public static void disarm() {
        RACE.set(null);
    }

    @Override
    public boolean insertIfAbsent(MealEntry entry) {
        MealEntry other = RACE.get();
        if (other != null && other.key().equals(entry.key()) && RACE.compareAndSet(other, null)) {
            tx.run(() -> super.insertIfAbsent(other));
        }
        return super.insertIfAbsent(entry);
    }
}
