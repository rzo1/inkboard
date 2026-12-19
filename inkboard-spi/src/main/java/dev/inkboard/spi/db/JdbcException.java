package dev.inkboard.spi.db;

import java.sql.SQLException;

/** Unchecked wrapper of a {@link SQLException} thrown by {@link Jdbc}. */
public class JdbcException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public JdbcException(String message, SQLException cause) {
        super(message, cause);
    }

    /** The JDBC exception that caused this one. */
    public SQLException sqlException() {
        return (SQLException) getCause();
    }
}
