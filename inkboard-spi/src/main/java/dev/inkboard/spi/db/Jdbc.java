package dev.inkboard.spi.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;

/**
 * Small helper for plain JDBC where JPA does not fit (bulk or PostgreSQL-specific SQL such as
 * {@code INSERT ... ON CONFLICT}, health probes). Normal entity access goes through JPA.
 *
 * <p>Every call takes a connection from the DataSource and gives it back. With the JTA-managed
 * DataSource of the server that means: inside a container transaction (an EJB method, or
 * {@code @Transactional}) the call uses the connection of that transaction and is committed or
 * rolled back together with the JPA work of the same transaction; outside a transaction each
 * statement is committed on its own. The helper itself never commits or rolls back.
 *
 * <p>Parameters are positional ({@code ?}). {@link Instant} parameters are bound as
 * {@code TIMESTAMP WITH TIME ZONE} in UTC. Thread-safe.
 */
public final class Jdbc {

    /** Work on a borrowed connection; the connection must not be closed or kept. */
    @FunctionalInterface
    public interface ConnectionWork<T> {

        T apply(Connection connection) throws SQLException;
    }

    private final DataSource dataSource;

    public Jdbc(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    public DataSource dataSource() {
        return dataSource;
    }

    /** All rows of a query. */
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... params) {
        return withConnection(sql, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                bind(statement, params);
                try (ResultSet rows = statement.executeQuery()) {
                    List<T> result = new ArrayList<>();
                    while (rows.next()) {
                        result.add(mapper.map(rows));
                    }
                    return result;
                }
            }
        });
    }

    /**
     * The single row of a query, or empty if there is none.
     *
     * @throws IllegalStateException if the query returns more than one row
     */
    public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
        List<T> rows = query(sql, mapper, params);
        if (rows.size() > 1) {
            throw new IllegalStateException("Expected at most one row, got " + rows.size() + ": " + sql);
        }
        return rows.isEmpty() ? Optional.empty() : Optional.ofNullable(rows.get(0));
    }

    /** INSERT, UPDATE or DELETE. @return the number of affected rows */
    public int update(String sql, Object... params) {
        return withConnection(sql, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                bind(statement, params);
                return statement.executeUpdate();
            }
        });
    }

    /** Any statement without parameters and without a result of interest (DDL, {@code SET LOCAL ...}). */
    public void execute(String sql) {
        withConnection(sql, connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
                return null;
            }
        });
    }

    /** Several statements on one connection. */
    public <T> T withConnection(ConnectionWork<T> work) {
        return withConnection("connection work", work);
    }

    private <T> T withConnection(String what, ConnectionWork<T> work) {
        try (Connection connection = dataSource.getConnection()) {
            return work.apply(connection);
        } catch (SQLException e) {
            // the SQL text is part of the message, parameter values never are
            throw new JdbcException("JDBC failure (" + e.getMessage() + ") in: " + what, e);
        }
    }

    private static void bind(PreparedStatement statement, Object... params) throws SQLException {
        if (params == null) {
            return;
        }
        for (int i = 0; i < params.length; i++) {
            Object value = params[i];
            if (value instanceof Instant instant) {
                statement.setObject(i + 1, instant.atOffset(ZoneOffset.UTC));
            } else if (value instanceof Enum<?> constant) {
                statement.setString(i + 1, constant.name());
            } else {
                statement.setObject(i + 1, value);
            }
        }
    }
}
