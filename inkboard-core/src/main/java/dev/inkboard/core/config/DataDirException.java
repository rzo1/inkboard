package dev.inkboard.core.config;

/** The configured data directory cannot be used. The message names the setting to change. */
public class DataDirException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    public DataDirException(String message) {
        super(message);
    }

    public DataDirException(String message, Throwable cause) {
        super(message, cause);
    }
}
