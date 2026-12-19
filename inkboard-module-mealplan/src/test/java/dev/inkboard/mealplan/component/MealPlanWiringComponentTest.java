package dev.inkboard.mealplan.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.mealplan.domain.LocalizedName;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealEntryRepository;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.domain.MealSlotRepository;
import dev.inkboard.mealplan.domain.MealSlotService;
import dev.inkboard.mealplan.domain.MealUsage;
import dev.inkboard.mealplan.testsupport.MealPlanComponentTestBase;
import dev.inkboard.mealplan.testsupport.TxRunner;
import dev.inkboard.mealplan.widget.MealWeekWidget;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.db.Jdbc;
import jakarta.inject.Inject;
import jakarta.transaction.TransactionalException;
import java.time.LocalDate;
import java.util.List;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Wiring of the module in a container: discovery, migrations, startup seeding, the OpenJPA slot
 * repository and the JDBC entry repository in JTA transactions.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class MealPlanWiringComponentTest extends MealPlanComponentTestBase {

    @Inject
    private ModuleRegistry registry;

    @Inject
    private Jdbc jdbc;

    @Inject
    private MealSlotService slotService;

    @Inject
    private MealSlotRepository slots;

    @Inject
    private MealEntryRepository entries;

    @Inject
    private TxRunner tx;

    @Test
    void theModuleAndItsWidgetAreDiscovered() {
        assertThat(registry.moduleIds()).contains("core", "mealplan");
        assertThat(registry.widgetTypesOf("mealplan")).extracting(WidgetType::id).containsExactly(MealWeekWidget.ID);
    }

    @Test
    void flywayCreatedTheModuleTablesAndOpenJpaNothingElse() {
        List<String> tables = jdbc.query("SELECT table_name FROM information_schema.tables WHERE table_schema = "
                + "current_schema() AND (table_name LIKE 'mealplan%' OR table_name = 'flyway_schema_history_mealplan')",
                row -> row.getString(1));

        assertThat(tables).containsExactlyInAnyOrder("mealplan_slot", "mealplan_entry", "flyway_schema_history_mealplan");
        assertThat(jdbc.query("SELECT \"version\" FROM \"flyway_schema_history_mealplan\" WHERE \"success\""
                + " AND \"version\" IS NOT NULL AND \"version\" <> '0'", row -> row.getString(1))).containsExactly("1");
    }

    @Test
    void theDefaultSlotsWereSeededAtStartupAfterTheMigrations() {
        List<MealSlot> seeded = slotService.all();

        assertThat(seeded).extracting(MealSlot::id).containsExactly("breakfast", "lunch", "dinner");
        assertThat(seeded).extracting(s -> s.name().de()).containsExactly("Frühstück", "Mittagessen", "Abendessen");
        assertThat(seeded).extracting(s -> s.name().en()).containsExactly("Breakfast", "Lunch", "Dinner");
        assertThat(seeded).allMatch(MealSlot::active);
        // seeding happens only once, on an empty table
        assertThat(slotService.ensureDefaults()).isFalse();
        // stored with umlauts as UTF-8 text, read back through plain JDBC
        assertThat(jdbc.queryOne("SELECT name_de FROM mealplan_slot WHERE id = 'breakfast'", row -> row.getString(1)))
                .contains("Frühstück");
    }

    @Test
    void repositoriesNeedTheCallersTransaction() {
        assertThatThrownBy(() -> entries.find(LocalDate.of(2026, 1, 5), "lunch"))
                .isInstanceOf(TransactionalException.class);
        assertThatThrownBy(() -> slots.findAll()).isInstanceOf(TransactionalException.class);
    }

    @Test
    void entryRepositoryRoundTrip() {
        LocalDate day = LocalDate.of(2026, 2, 2);
        MealEntry entry = new MealEntry(day, "lunch", "Käsespätzle mit Röstzwiebeln", "Zeile 1\nZeile 2");

        tx.run(() -> entries.save(entry));
        assertThat(tx.inNewTransaction(() -> entries.find(day, "lunch"))).contains(entry);
        assertThat(tx.inNewTransaction(() -> entries.findBetween(day.minusDays(1), day))).containsExactly(entry);

        MealEntry changed = MealEntry.of(day, "lunch", "Linsensuppe");
        tx.run(() -> entries.save(changed));
        assertThat(tx.inNewTransaction(() -> entries.find(day, "lunch"))).contains(changed);
        assertThat(tx.inNewTransaction(() -> entries.insertIfAbsent(MealEntry.of(day, "lunch", "Pizza")))).isFalse();
        assertThat(tx.inNewTransaction(() -> entries.find(day, "lunch"))).contains(changed);
        assertThat(tx.inNewTransaction(() -> entries.countBySlot("lunch"))).isGreaterThanOrEqualTo(1L);
        assertThat(tx.inNewTransaction(() -> entries.usageHistory())).contains(new MealUsage("Linsensuppe", day));

        assertThat(tx.inNewTransaction(() -> entries.delete(day, "lunch"))).isTrue();
        assertThat(tx.inNewTransaction(() -> entries.delete(day, "lunch"))).isFalse();
        assertThat(tx.inNewTransaction(() -> entries.find(day, "lunch"))).isEmpty();
    }

    @Test
    void slotRepositoryRoundTripAndForeignKey() {
        MealSlot created = slotService.create(null, LocalizedName.of("Nachtisch", "Dessert"), true);
        assertThat(created.id()).isEqualTo("nachtisch");
        assertThat(created.sortOrder()).isGreaterThan(30);

        MealSlot renamed = slotService.update("nachtisch", LocalizedName.of("Süßes", null), false);
        assertThat(tx.inNewTransaction(() -> slots.find("nachtisch"))).contains(renamed);
        assertThat(renamed.name().en()).isEqualTo("Süßes");
        assertThat(renamed.active()).isFalse();

        assertThat(slotService.delete("nachtisch")).isTrue();
        assertThat(tx.inNewTransaction(() -> slots.find("nachtisch"))).isEmpty();

        // an entry for a slot that does not exist is refused by the database itself
        assertThatThrownBy(() -> tx.run(() -> entries.save(MealEntry.of(LocalDate.of(2026, 2, 3), "nachtisch", "Eis"))))
                .isNotNull();
        assertThat(tx.inNewTransaction(() -> entries.find(LocalDate.of(2026, 2, 3), "nachtisch"))).isEmpty();
    }
}
