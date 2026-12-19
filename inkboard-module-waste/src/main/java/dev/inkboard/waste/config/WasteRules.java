package dev.inkboard.waste.config;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.waste.type.WasteRule;
import dev.inkboard.waste.type.WasteType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.PreparedStatement;
import java.util.List;

/**
 * The keyword rules (plain JDBC: the list is replaced as a whole). Replacements are serialized by locking the single
 * row of {@code waste_rule_set} and carry the revision the editor started from (optimistic concurrency: a second tab
 * that edits an outdated list gets a conflict instead of silently overwriting the first one's change).
 */
@ApplicationScoped
public class WasteRules {

    /** The rule list and its revision. */
    public record RuleSet(int revision, List<WasteRule> rules) {

        public RuleSet {
            rules = List.copyOf(rules);
        }
    }

    /**
     * Outcome of a replacement.
     *
     * @param replaced {@code false}: the expected revision was outdated, nothing changed
     * @param current  the rules after the call
     */
    public record Replaced(boolean replaced, RuleSet current) {
    }

    @Inject
    private Jdbc jdbc;

    /** For tests without CDI. */
    public static WasteRules of(Jdbc jdbc) {
        WasteRules rules = new WasteRules();
        rules.jdbc = jdbc;
        return rules;
    }

    /** Revision and rules, read in one statement (one snapshot: never a revision with another revision's rules). */
    public RuleSet current() {
        int[] revision = {0};
        List<WasteRule> rules = jdbc.query("SELECT s.revision, r.keyword, r.type_id FROM waste_rule_set s "
                + "LEFT JOIN waste_rule r ON TRUE WHERE s.id = 1 ORDER BY r.position", rows -> {
                    revision[0] = rows.getInt(1);
                    return rule(rows.getString(2), rows.getString(3));
                }).stream().filter(rule -> rule != null).toList();
        return new RuleSet(revision[0], rules);
    }

    /** The rules in their order; rows with an unknown type (never written by Inkboard) are skipped. */
    public List<WasteRule> rules() {
        return jdbc.query("SELECT keyword, type_id FROM waste_rule ORDER BY position",
                rows -> rule(rows.getString(1), rows.getString(2))).stream().filter(rule -> rule != null).toList();
    }

    private static WasteRule rule(String keyword, String typeId) {
        WasteType type = WasteType.parse(typeId).orElse(null);
        return keyword == null || type == null || type == WasteType.OTHER ? null : new WasteRule(keyword, type);
    }

    /** Replaces all rules if {@code expectedRevision} is still current. */
    @Transactional
    public Replaced replace(int expectedRevision, List<WasteRule> rules) {
        int revision = jdbc.queryOne("SELECT revision FROM waste_rule_set WHERE id = 1 FOR UPDATE",
                rows -> rows.getInt(1)).orElseThrow(() -> new IllegalStateException("waste_rule_set is empty"));
        if (revision != expectedRevision) {
            return new Replaced(false, new RuleSet(revision, rules()));
        }
        jdbc.update("DELETE FROM waste_rule");
        jdbc.withConnection(connection -> {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO waste_rule (position, keyword, type_id) VALUES (?, ?, ?)")) {
                int position = 0;
                for (WasteRule rule : rules) {
                    insert.setInt(1, position++);
                    insert.setString(2, rule.keyword());
                    insert.setString(3, rule.type().id());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            return null;
        });
        jdbc.update("UPDATE waste_rule_set SET revision = ? WHERE id = 1", revision + 1);
        return new Replaced(true, new RuleSet(revision + 1, List.copyOf(rules)));
    }
}
