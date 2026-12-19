package dev.inkboard.mealplan.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.mealplan.domain.ConflictPolicy;
import dev.inkboard.mealplan.domain.CopyConflictException;
import dev.inkboard.mealplan.domain.InMemoryMealEntryRepository;
import dev.inkboard.mealplan.domain.InMemoryMealSlotRepository;
import dev.inkboard.mealplan.domain.IsoWeek;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealPlanService;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Adversary, M4/M6 pre-work round 1 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>{@code MealPlanService.copyWeek} decides "free slot → copy" from a read of the target week and
 * then writes with {@code MealEntryRepository.save}, whose contract is "insert or replace"
 * (MealEntryRepository.java:22, MealPlanService.java:149). An entry that another phone saves into the
 * target week between that read and the write (READ COMMITTED, no row exists to lock) is silently
 * replaced, even with {@code SKIP_EXISTING} or {@code FAIL}, which promise to never touch existing
 * target entries. The in-memory fake cannot show this because nothing happens between the calls.
 *
 * <p>Expected: entries classified as "copied" are written insert-only (e.g. {@code insertIfAbsent} /
 * JPA {@code persist} hitting the unique key), so the race ends in a conflict/rollback instead of
 * overwriting the other phone's entry.
 */
class CopyWeekConcurrentInsertTest {

    private static final IsoWeek SOURCE = IsoWeek.parse("2026-W49");
    private static final IsoWeek TARGET = IsoWeek.parse("2026-W50");

    /** The other phone commits its entry right after copyWeek read the target week. */
    static final class RacingRepository extends InMemoryMealEntryRepository {
        volatile MealEntry concurrent;

        @Override
        public List<MealEntry> findBetween(LocalDate from, LocalDate toInclusive) {
            List<MealEntry> result = super.findBetween(from, toInclusive);
            MealEntry c = concurrent;
            if (c != null && from.equals(TARGET.monday())) {
                concurrent = null;
                save(c);
            }
            return result;
        }
    }

    @ParameterizedTest
    @EnumSource(value = ConflictPolicy.class, names = {"SKIP_EXISTING", "FAIL"})
    void copyDoesNotOverwriteAnEntrySavedConcurrently(ConflictPolicy policy) {
        RacingRepository entries = new RacingRepository();
        MealPlanService service = new MealPlanService(entries, InMemoryMealSlotRepository.withDefaults());
        entries.with(List.of(MealEntry.of(SOURCE.monday(), "lunch", "Linsensuppe")));
        MealEntry fromOtherPhone = MealEntry.of(TARGET.monday(), "lunch", "Geburtstagsessen bei Oma");
        entries.concurrent = fromOtherPhone;

        Throwable thrown = catchThrowable(() -> service.copyWeek(SOURCE, TARGET, policy));

        assertThat(thrown == null || thrown instanceof CopyConflictException || thrown instanceof IllegalStateException)
                .as("unexpected %s", thrown).isTrue();
        assertThat(entries.find(TARGET.monday(), "lunch")).contains(fromOtherPhone);
    }
}
