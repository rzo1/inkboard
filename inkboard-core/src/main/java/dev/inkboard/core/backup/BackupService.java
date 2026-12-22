package dev.inkboard.core.backup;

import dev.inkboard.core.db.DataSources;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;
import javax.sql.DataSource;

/**
 * Logical backup of the Inkboard database, made inside the Inkboard container without extra binaries
 * (no {@code pg_dump} in the image): a gzip-compressed SQL script in PostgreSQL's plain dump style that
 * {@code psql} restores (see guide/operations.md, "Backup and restore").
 *
 * <p><b>Consistent:</b> one {@code REPEATABLE READ READ ONLY} transaction on the non-JTA DataSource, so all
 * tables are read from the same snapshot. <b>Data only:</b> the schema is Flyway's: the script restores into
 * a database that an Inkboard of the <em>same version</em> has created (start it once on the empty database,
 * stop it, restore). The script checks that first: it compares the applied migrations of every module with
 * the ones recorded in the backup and aborts with an explanation on a mismatch; after the restore a newer
 * Inkboard migrates the data forward as usual.
 *
 * <p>The script runs in one transaction ({@code BEGIN ... COMMIT}, psql with {@code ON_ERROR_STOP}): it
 * truncates all Inkboard tables, loads every table with {@code COPY ... FROM stdin} (parents before
 * children), and sets the identity sequences behind the restored ids. Values are exported as their
 * PostgreSQL text representation ({@code column::text}), which {@code COPY} reads back exactly.
 * Flyway's history tables are not part of the data (they only describe the schema, which the check
 * guarantees to be equal).
 *
 * <p>Secrets in the database (CalDAV passwords, Kindle tokens) stay encrypted; the key file
 * {@code secret.key} is in the data directory, not in the database, and must be backed up with it.
 */
@ApplicationScoped
public class BackupService {

    /** Flyway's history tables of the modules: {@code flyway_schema_history_<module>}. */
    static final String HISTORY_PREFIX = "flyway_schema_history_";

    private static final Pattern PLAIN_NAME = Pattern.compile("[a-z_][a-z0-9_]{0,62}");

    @Inject
    private DataSources dataSources;

    /** For tests without CDI. */
    public static BackupService of(DataSource unmanaged) {
        BackupService service = new BackupService();
        service.direct = unmanaged;
        return service;
    }

    private DataSource direct;

    /**
     * Writes the gzip-compressed script to {@code out} (not closed).
     *
     * @param now creation time, written into the header
     */
    public void writeGzip(OutputStream out, Instant now) throws IOException {
        GZIPOutputStream gzip = new GZIPOutputStream(out, 64 * 1024);
        write(gzip, now);
        gzip.finish();
    }

    /** Writes the plain script to {@code out} (not closed). */
    public void write(OutputStream out, Instant now) throws IOException {
        Writer writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), 64 * 1024);
        DataSource dataSource = direct != null ? direct : dataSources.unmanaged();
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            int isolation = connection.getTransactionIsolation();
            boolean readOnly = connection.isReadOnly();
            try {
                connection.setAutoCommit(false);
                connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                connection.setReadOnly(true);
                try (Statement statement = connection.createStatement()) {
                    // the maintenance pool has no statement timeout: one generous bound for the whole export
                    statement.execute("SET LOCAL statement_timeout = '10min'");
                }
                export(connection, writer, now);
                writer.flush();
            } finally {
                connection.rollback();
                connection.setReadOnly(readOnly);
                connection.setTransactionIsolation(isolation);
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            throw new IOException("Backup failed: " + e.getMessage(), e);
        }
    }

    private void export(Connection connection, Writer out, Instant now) throws SQLException, IOException {
        Set<String> allTables = tables(connection);
        List<String> histories = allTables.stream().filter(t -> t.startsWith(HISTORY_PREFIX)).sorted().toList();
        List<String> dataTables = order(allTables.stream().filter(t -> !t.startsWith(HISTORY_PREFIX)).toList(),
                foreignKeys(connection));
        Map<String, String> versions = new TreeMap<>();
        for (String history : histories) {
            versions.put(history, appliedVersions(connection, history));
        }

        out.write("-- Inkboard backup (logical, data only), created " + now + "\n");
        out.write("-- Restore into the database of an Inkboard of the same version (guide/operations.md, \"Backup and restore\"):\n");
        out.write("--   gunzip -c <file>.sql.gz | psql -v ON_ERROR_STOP=1 -U <user> -d <database>\n");
        out.write("-- The secret key file of the data directory (secret.key) is not part of this backup.\n");
        for (Map.Entry<String, String> version : versions.entrySet()) {
            out.write("-- schema " + version.getKey().substring(HISTORY_PREFIX.length()) + ": " + version.getValue()
                    + "\n");
        }
        out.write("\\set ON_ERROR_STOP on\n");
        out.write("SET client_encoding = 'UTF8';\n");
        out.write("SET standard_conforming_strings = on;\n");
        out.write("BEGIN;\n");
        out.write(schemaCheck(versions));
        out.write("TRUNCATE TABLE " + String.join(", ", dataTables) + ";\n");
        for (String table : dataTables) {
            copy(connection, table, out);
        }
        for (String[] identity : identities(connection)) {
            if (dataTables.contains(identity[0])) {
                out.write("SELECT setval(pg_get_serial_sequence('" + identity[0] + "', '" + identity[1] + "'), "
                        + "COALESCE((SELECT max(" + identity[1] + ") FROM " + identity[0] + "), 0) + 1, false);\n");
            }
        }
        out.write("COMMIT;\n");
    }

    /** A plpgsql block that aborts the restore unless every module's applied migrations equal the backup's. */
    static String schemaCheck(Map<String, String> versions) {
        StringBuilder sql = new StringBuilder("DO $inkboard$\nBEGIN\n");
        for (Map.Entry<String, String> version : versions.entrySet()) {
            String table = version.getKey();
            String module = table.substring(HISTORY_PREFIX.length());
            sql.append("  IF to_regclass('").append(table).append("') IS NULL THEN\n")
                    .append("    RAISE EXCEPTION 'Inkboard restore: module % has no tables in this database. Start the "
                            + "same Inkboard version once on the empty database (it creates the tables), stop it, then "
                            + "restore.', '").append(module).append("';\n")
                    .append("  END IF;\n")
                    .append("  IF (").append(versionsQuery(table)).append(") IS DISTINCT FROM '")
                    .append(version.getValue()).append("' THEN\n")
                    .append("    RAISE EXCEPTION 'Inkboard restore: schema of module % differs from the backup (backup: "
                            + "%). Restore with the Inkboard version the backup was made with, then upgrade.', '")
                    .append(module).append("', '").append(version.getValue()).append("';\n")
                    .append("  END IF;\n");
        }
        return sql.append("END\n$inkboard$;\n").toString();
    }

    private static void copy(Connection connection, String table, Writer out) throws SQLException, IOException {
        List<String> columns = columns(connection, table);
        List<String> primaryKey = primaryKey(connection, table);
        boolean binary = hasBinaryColumn(connection, table);
        out.write("COPY " + table + " (" + String.join(", ", columns) + ") FROM stdin;\n");
        StringBuilder select = new StringBuilder("SELECT ");
        for (int i = 0; i < columns.size(); i++) {
            select.append(i == 0 ? "" : ", ").append(columns.get(i)).append("::text");
        }
        select.append(" FROM ").append(table).append(" ORDER BY ");
        if (binary && !primaryKey.isEmpty()) {
            // large values (photos): ordered by the key, so PostgreSQL streams the rows in index order instead of
            // sorting their text forms
            select.append(String.join(", ", primaryKey));
        } else {
            for (int i = 1; i <= columns.size(); i++) {
                select.append(i == 1 ? "" : ", ").append(i);
            }
        }
        try (PreparedStatement statement = connection.prepareStatement(select.toString())) {
            // a row of a table with BYTEA columns can be megabytes as text: few rows per round trip
            statement.setFetchSize(binary ? BINARY_FETCH_SIZE : 500);
            try (ResultSet rows = statement.executeQuery()) {
                StringBuilder line = new StringBuilder();
                while (rows.next()) {
                    line.setLength(0);
                    for (int i = 1; i <= columns.size(); i++) {
                        if (i > 1) {
                            line.append('\t');
                        }
                        appendCopyValue(line, rows.getString(i));
                    }
                    line.append('\n');
                    out.write(line.toString());
                }
            }
        }
        out.write("\\.\n");
    }

    /** One value in COPY's text format: {@code \N} for NULL; backslash, tab, line feed and CR escaped. */
    static void appendCopyValue(StringBuilder line, String value) {
        if (value == null) {
            line.append("\\N");
            return;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> line.append("\\\\");
                case '\t' -> line.append("\\t");
                case '\n' -> line.append("\\n");
                case '\r' -> line.append("\\r");
                default -> line.append(c);
            }
        }
    }

    /** Base tables of the current schema (Inkboard's tables only, never other schemas). */
    private static Set<String> tables(Connection connection) throws SQLException {
        Set<String> tables = new LinkedHashSet<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT table_name FROM "
                + "information_schema.tables WHERE table_schema = current_schema() AND table_type = 'BASE TABLE' "
                + "ORDER BY table_name");
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                tables.add(plain(rows.getString(1)));
            }
        }
        return tables;
    }

    /** Rows per round trip for tables with {@code BYTEA} columns (photos: about 1-2 MB per row as hex text). */
    static final int BINARY_FETCH_SIZE = 4;

    private static boolean hasBinaryColumn(Connection connection, String table) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND data_type = 'bytea' LIMIT 1")) {
            statement.setString(1, table);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    /** The primary key columns of a table in key order; empty if it has none. */
    private static List<String> primaryKey(Connection connection, String table) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT a.attname FROM pg_index i "
                + "JOIN pg_class c ON c.oid = i.indrelid JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "JOIN LATERAL unnest(i.indkey) WITH ORDINALITY AS k(attnum, ord) ON TRUE "
                + "JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum = k.attnum "
                + "WHERE i.indisprimary AND c.relname = ? AND n.nspname = current_schema() ORDER BY k.ord")) {
            statement.setString(1, table);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    columns.add(plain(rows.getString(1)));
                }
            }
        }
        return columns;
    }

    private static List<String> columns(Connection connection, String table) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT column_name FROM "
                + "information_schema.columns WHERE table_schema = current_schema() AND table_name = ? "
                + "AND is_generated = 'NEVER' ORDER BY ordinal_position")) {
            statement.setString(1, table);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    columns.add(plain(rows.getString(1)));
                }
            }
        }
        return columns;
    }

    /** child table -> the tables its foreign keys reference. */
    private static Map<String, Set<String>> foreignKeys(Connection connection) throws SQLException {
        Map<String, Set<String>> parents = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT child.relname, parent.relname "
                + "FROM pg_constraint c JOIN pg_class child ON child.oid = c.conrelid "
                + "JOIN pg_class parent ON parent.oid = c.confrelid "
                + "JOIN pg_namespace n ON n.oid = child.relnamespace "
                + "WHERE c.contype = 'f' AND n.nspname = current_schema()");
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                parents.computeIfAbsent(rows.getString(1), k -> new LinkedHashSet<>()).add(rows.getString(2));
            }
        }
        return parents;
    }

    /** {table, column} of every identity column of the current schema. */
    private static List<String[]> identities(Connection connection) throws SQLException {
        List<String[]> identities = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT table_name, column_name FROM "
                + "information_schema.columns WHERE table_schema = current_schema() AND is_identity = 'YES' "
                + "ORDER BY table_name, column_name");
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                identities.add(new String[] {plain(rows.getString(1)), plain(rows.getString(2))});
            }
        }
        return identities;
    }

    private static String appliedVersions(Connection connection, String history) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(versionsQuery(history));
                ResultSet rows = statement.executeQuery()) {
            String versions = rows.next() ? rows.getString(1) : null;
            return versions == null ? "" : versions.replace("'", "");
        }
    }

    /**
     * The applied migrations of one module, e.g. {@code 1,2,3}. Flyway's baseline rows are left out: whether a
     * module got one ({@code baselineOnMigrate}) depends only on whether other modules' tables existed when it
     * was migrated first, i.e. on the installation's history, not on its schema.
     */
    static String versionsQuery(String history) {
        return "SELECT COALESCE(string_agg(version, ',' ORDER BY installed_rank), '') FROM " + history
                + " WHERE success AND type <> 'BASELINE'";
    }

    /** Tables ordered so that every referenced (parent) table comes before the tables referencing it. */
    static List<String> order(List<String> tables, Map<String, Set<String>> parents) {
        List<String> ordered = new ArrayList<>();
        Set<String> visiting = new LinkedHashSet<>();
        for (String table : tables.stream().sorted().toList()) {
            visit(table, tables, parents, ordered, visiting);
        }
        return ordered;
    }

    private static void visit(String table, List<String> tables, Map<String, Set<String>> parents,
            List<String> ordered, Set<String> visiting) {
        if (ordered.contains(table) || !tables.contains(table) || !visiting.add(table)) {
            return; // done, foreign, or a cycle (self reference): COPY order does not matter then
        }
        for (String parent : parents.getOrDefault(table, Set.of()).stream().sorted().toList()) {
            if (!parent.equals(table)) {
                visit(parent, tables, parents, ordered, visiting);
            }
        }
        visiting.remove(table);
        ordered.add(table);
    }

    /** Identifiers go into the script unquoted: only plain lower-case names (all of Inkboard's) are accepted. */
    private static String plain(String name) throws SQLException {
        if (name == null || !PLAIN_NAME.matcher(name).matches()) {
            throw new SQLException("Unexpected identifier in the Inkboard schema: " + name);
        }
        return name;
    }
}
