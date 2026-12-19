package dev.inkboard.mealplan.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.InkboardStartup;
import dev.inkboard.core.config.DataDirectory;
import dev.inkboard.core.db.DataSources;
import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.mealplan.MealPlanModule;
import dev.inkboard.mealplan.domain.ConflictPolicy;
import dev.inkboard.mealplan.domain.CopyConflictException;
import dev.inkboard.mealplan.domain.CopyResult;
import dev.inkboard.mealplan.domain.IsoWeek;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealPlanService;
import dev.inkboard.mealplan.domain.MealSlotService;
import dev.inkboard.mealplan.persistence.JpaMealSlotRepository;
import dev.inkboard.mealplan.startup.MealPlanStartup;
import dev.inkboard.mealplan.web.MealPlanExceptionMappers;
import dev.inkboard.mealplan.web.MealPlanResource;
import dev.inkboard.mealplan.widget.MealWeekWidget;
import dev.inkboard.mealplan.widget.MealWidgetDataService;
import dev.inkboard.mealplan.testsupport.Http;
import dev.inkboard.mealplan.testsupport.MealPlanComponentTestBase;
import dev.inkboard.mealplan.testsupport.MovableClock;
import dev.inkboard.mealplan.testsupport.RacingEntryRepository;
import dev.inkboard.mealplan.testsupport.TxRunner;
import dev.inkboard.spi.db.Jdbc;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;
import jakarta.ws.rs.core.Response;
import java.time.LocalDate;
import java.util.List;
import java.util.Properties;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * "Copy week" is one JTA transaction on the real database: with {@code FAIL}, a conflict that appears
 * only while the copy writes (another phone commits an entry into the target week after the copy
 * has read it) rolls back the entries the copy had already inserted; the {@link CopyConflictException}
 * reaches the caller unwrapped, after the rollback, and the exception mapper turns it into 409.
 *
 * <p>Same deployment as {@link MealPlanComponentTestBase}, with {@link RacingEntryRepository} (a
 * subclass of the production JDBC repository) in place of the production entry repository.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class CopyWeekTransactionComponentTest {

    private static final IsoWeek SOURCE = IsoWeek.parse("2026-W49");
    private static final IsoWeek TARGET = IsoWeek.parse("2026-W50");

    @Module
    @Classes(cdi = true, value = {
            InkboardStartup.class, CoreModule.class, DataSources.class, ModuleMigrator.class, ModuleRegistry.class,
            DataDirectory.class,
            MealPlanModule.class, MealPlanStartup.class, MealPlanService.class, MealSlotService.class,
            JpaMealSlotRepository.class, RacingEntryRepository.class, MealWidgetDataService.class,
            MealWeekWidget.class, MealPlanResource.class,
            MovableClock.class, TxRunner.class})
    public WebApp app() {
        return new WebApp().contextRoot("inkboard");
    }

    @Module
    public Persistence persistence() throws Exception {
        return MealPlanComponentTestBase.modulePersistence();
    }

    @Configuration
    public Properties configuration() {
        return MealPlanComponentTestBase.containerProperties(getClass().getSimpleName());
    }

    @Inject
    private MealPlanService plan;

    @Inject
    private MealPlanResource resource;

    @Inject
    private Jdbc jdbc;

    @AfterEach
    void cleanUp() {
        RacingEntryRepository.disarm();
        jdbc.update("DELETE FROM mealplan_entry");
    }

    private void sourceWeek() {
        plan.save(SOURCE.monday(), "lunch", "Linsensuppe mit Spätzle", null);
        plan.save(SOURCE.monday().plusDays(1), "lunch", "Maultaschen", null);
        plan.save(SOURCE.monday().plusDays(2), "dinner", "Flammkuchen", "mit Lauch");
    }

    private List<String> targetWeek() {
        return jdbc.query("SELECT entry_date || ' ' || slot_id || ' ' || meal_text FROM mealplan_entry "
                + "WHERE entry_date BETWEEN ? AND ? ORDER BY entry_date, slot_id", row -> row.getString(1),
                TARGET.monday(), TARGET.sunday());
    }

    @Test
    void aConflictThatAppearsWhileCopyingRollsBackTheWholeCopy() {
        sourceWeek();
        LocalDate tuesday = TARGET.monday().plusDays(1);
        RacingEntryRepository.arm(MealEntry.of(tuesday, "lunch", "Geburtstagsessen bei Oma"));

        Throwable thrown = catchThrowable(() -> plan.copyWeek(SOURCE, TARGET, ConflictPolicy.FAIL));

        // unwrapped through the @Transactional boundary, so the JAX-RS mapper for this type applies
        assertThat(thrown).isInstanceOf(CopyConflictException.class);
        // Monday's lunch was inserted before the conflict appeared: rolled back with the transaction
        assertThat(targetWeek()).containsExactly(tuesday + " lunch Geburtstagsessen bei Oma");

        Response response = new MealPlanExceptionMappers.CopyConflict().toResponse((CopyConflictException) thrown);
        assertThat(response.getStatus()).isEqualTo(409);
        JsonObject body = Http.object(response);
        assertThat(body.getString("code")).isEqualTo("conflict");
        JsonObject conflict = body.getJsonObject("current").getJsonArray("conflicts").getJsonObject(0);
        assertThat(conflict.getString("date")).isEqualTo(tuesday.toString());
        assertThat(conflict.getString("slotId")).isEqualTo("lunch");
        assertThat(conflict.getJsonObject("incoming").getString("text")).isEqualTo("Maultaschen");
        assertThat(conflict.getJsonObject("existing").getString("text")).isEqualTo("Geburtstagsessen bei Oma");
    }

    @Test
    void withSkipExistingTheConcurrentEntryIsKeptAndTheRestIsCopied() {
        sourceWeek();
        LocalDate tuesday = TARGET.monday().plusDays(1);
        RacingEntryRepository.arm(MealEntry.of(tuesday, "lunch", "Geburtstagsessen bei Oma"));

        CopyResult result = plan.copyWeek(SOURCE, TARGET, ConflictPolicy.SKIP_EXISTING);

        assertThat(result.copied()).hasSize(2);
        assertThat(result.skippedConflicts()).hasSize(1);
        assertThat(targetWeek()).containsExactly(
                TARGET.monday() + " lunch Linsensuppe mit Spätzle",
                tuesday + " lunch Geburtstagsessen bei Oma",
                TARGET.monday().plusDays(2) + " dinner Flammkuchen");
    }

    @Test
    void conflictsVisibleBeforeTheCopyGive409OverRestAndWriteNothing() {
        sourceWeek();
        plan.save(TARGET.monday(), "lunch", "Pizza", null);

        Throwable thrown = catchThrowable(() -> resource.copyWeek(TARGET.toString(), Http.body("{\"policy\":\"fail\"}")));

        assertThat(thrown).isInstanceOf(CopyConflictException.class);
        assertThat(targetWeek()).containsExactly(TARGET.monday() + " lunch Pizza");
        Response response = new MealPlanExceptionMappers.CopyConflict().toResponse((CopyConflictException) thrown);
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getHeaderString("Cache-Control")).isEqualTo("no-store");

        // the user then chooses "overwrite": the copy goes through and is idempotent
        Response overwritten = resource.copyWeek(TARGET.toString(), Http.body("{\"policy\":\"overwrite\"}"));
        assertThat(overwritten.getStatus()).isEqualTo(200);
        assertThat(Http.object(overwritten).getInt("written")).isEqualTo(3);
        assertThat(targetWeek()).hasSize(3).contains(TARGET.monday() + " lunch Linsensuppe mit Spätzle");
        Response again = resource.copyWeek(TARGET.toString(), Http.body("{}"));
        assertThat(Http.object(again).getInt("written")).isZero();
        assertThat(Http.object(again).getJsonArray("unchanged")).hasSize(3);
    }
}
