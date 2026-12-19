package dev.inkboard.weather.warnings;

import java.io.IOException;

/** The DWD answer is not a usable GeoJSON feature collection (e.g. a WFS exception report). */
public class WarningsParseException extends IOException {

    public WarningsParseException(String message) {
        super(message);
    }

    public WarningsParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
