package dev.inkboard.core.db;

/** The database bootstrap settings cannot be used; the message names the environment variable to fix. */
public class DatabaseConfigException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DatabaseConfigException(String message) {
        super(message);
    }

    public DatabaseConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
