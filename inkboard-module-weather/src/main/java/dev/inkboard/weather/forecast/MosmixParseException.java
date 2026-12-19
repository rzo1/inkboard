package dev.inkboard.weather.forecast;

import java.io.IOException;

/** A MOSMIX KMZ/KML file is malformed, truncated, too large or not the expected product. */
public class MosmixParseException extends IOException {

    private static final long serialVersionUID = 1L;

    public MosmixParseException(String message) {
        super(message);
    }

    public MosmixParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
