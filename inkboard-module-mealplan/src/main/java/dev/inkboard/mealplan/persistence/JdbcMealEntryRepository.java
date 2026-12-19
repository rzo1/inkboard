package dev.inkboard.mealplan.persistence;

import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealEntryRepository;
import dev.inkboard.mealplan.domain.MealSlotNotFoundException;
import dev.inkboard.mealplan.domain.MealUsage;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.db.JdbcException;
import dev.inkboard.spi.db.RowMapper;
import dev.inkboard.spi.db.SqlStates;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Meal entries with the JDBC helper of the SPI on the JTA DataSource, so every statement joins the
 * caller's transaction ({@code MANDATORY}: the services own the transaction boundaries).
 *
 * <p>Why JDBC and not JPA: the identity is the natural key {@code (entry_date, slot_id)}, and the two
 * writes that matter are SQL-shaped. {@link #insertIfAbsent} is one PostgreSQL
 * {@code INSERT ... ON CONFLICT (entry_date, slot_id) DO NOTHING}; {@link #save} is an upsert built from an
 * {@code UPDATE} and that insert. JPA {@code persist} would only find a concurrent insert at flush or
 * commit, as a constraint violation that marks the JTA transaction rollback-only.
 *
 * <p>Concurrency (PostgreSQL, READ COMMITTED): an entry committed by another request before the statement
 * makes the insert a no-op. An insert of the same key by a transaction that has not committed yet makes
 * ours wait on the primary key until the other transaction ends; then it is a no-op (committed) or inserts
 * (rolled back). No error is raised for a conflict, so the caller's transaction stays usable (in
 * PostgreSQL any failed statement aborts the whole transaction, so catching a duplicate key error would
 * not work).
 *
 * <p>A slot deleted concurrently: the foreign key check of the insert waits for the deleting transaction
 * and fails with SQL state 23503 if it committed; that becomes {@link MealSlotNotFoundException}.
 */
@ApplicationScoped
@Transactional(Transactional.TxType.MANDATORY)
public class JdbcMealEntryRepository implements MealEntryRepository {

    private static final String COLUMNS = "entry_date, slot_id, meal_text, notes";

    private static final RowMapper<MealEntry> ENTRY = row -> new MealEntry(row.getObject(1, LocalDate.class),
            row.getString(2), row.getString(3), row.getString(4));

    static final String INSERT_IF_ABSENT = "INSERT INTO mealplan_entry (" + COLUMNS + ", updated_ms) "
            + "VALUES (?, ?, ?, ?, ?) ON CONFLICT (entry_date, slot_id) DO NOTHING";

    private Jdbc jdbc;
    private Clock clock;

    protected JdbcMealEntryRepository() {
        // for the CDI proxy
    }

    @Inject
    public JdbcMealEntryRepository(Jdbc jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public List<MealEntry> findBetween(LocalDate from, LocalDate toInclusive) {
        return jdbc.query("SELECT " + COLUMNS + " FROM mealplan_entry WHERE entry_date BETWEEN ? AND ? "
                + "ORDER BY entry_date, slot_id", ENTRY, from, toInclusive);
    }

    @Override
    public Optional<MealEntry> find(LocalDate date, String slotId) {
        return jdbc.queryOne("SELECT " + COLUMNS + " FROM mealplan_entry WHERE entry_date = ? AND slot_id = ?",
                ENTRY, date, slotId);
    }

    /** Upsert, last writer wins: update; if there was nothing to update, insert; if that lost a race, update. */
    @Override
    public void save(MealEntry entry) {
        if (update(entry) == 1) {
            return;
        }
        if (insertIfAbsent(entry)) {
            return;
        }
        if (update(entry) != 1) {
            // inserted and deleted again by others in between: very unlikely, let the client retry
            throw new IllegalStateException("meal entry " + entry.key() + " changed concurrently, please retry");
        }
    }

    private int update(MealEntry entry) {
        return jdbc.update("UPDATE mealplan_entry SET meal_text = ?, notes = ?, updated_ms = ? "
                + "WHERE entry_date = ? AND slot_id = ?",
                entry.text(), entry.notes(), clock.millis(), entry.date(), entry.slotId());
    }

    /** @throws MealSlotNotFoundException if the slot was deleted concurrently (foreign key, SQL state 23503) */
    @Override
    public boolean insertIfAbsent(MealEntry entry) {
        try {
            return jdbc.update(INSERT_IF_ABSENT, entry.date(), entry.slotId(), entry.text(), entry.notes(),
                    clock.millis()) == 1;
        } catch (JdbcException e) {
            if (SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION)) {
                throw new MealSlotNotFoundException(entry.slotId());
            }
            throw e;
        }
    }

    @Override
    public boolean delete(LocalDate date, String slotId) {
        return jdbc.update("DELETE FROM mealplan_entry WHERE entry_date = ? AND slot_id = ?", date, slotId) > 0;
    }

    @Override
    public long countBySlot(String slotId) {
        return jdbc.queryOne("SELECT COUNT(*) FROM mealplan_entry WHERE slot_id = ?", row -> row.getLong(1), slotId)
                .orElse(0L);
    }

    @Override
    public List<MealUsage> usageHistory() {
        return jdbc.query("SELECT meal_text, entry_date FROM mealplan_entry",
                row -> new MealUsage(row.getString(1), row.getObject(2, LocalDate.class)));
    }
}
