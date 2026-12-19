package dev.inkboard.weather.forecast;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.io.LimitedInputStream;
import dev.inkboard.weather.widget.WeatherMessages;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;

/**
 * Category of a failed DWD download (forecast or station catalog), shown on the status page in the UI language
 * ({@code failure.<NAME>} in the weather message catalog) next to the technical detail.
 */
public enum WeatherFailure {
    TIMEOUT, HTTP_STATUS, TOO_LARGE, INVALID_RESPONSE, NETWORK, INTERNAL;

    /** The category of what a fetch threw (pure logic). */
    public static WeatherFailure of(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 20; depth++, cause = cause.getCause()) {
            if (cause instanceof TimeoutException || cause instanceof HttpTimeoutException
                    || cause instanceof OutboundHttpException outbound
                            && outbound.kind() == OutboundHttpException.Kind.TIMEOUT) {
                return TIMEOUT;
            }
        }
        return switch (failure) {
            case MosmixParseException parse -> INVALID_RESPONSE;
            case LimitedInputStream.LimitExceededException limit -> TOO_LARGE;
            // the fetcher reports a body over its limit with status 200, other answers with their status
            case FetchException fetch when fetch.statusCode() == 200 -> TOO_LARGE;
            case FetchException fetch when fetch.statusCode() > 0 -> HTTP_STATUS;
            case FetchException fetch -> NETWORK;
            // what is left are plausibility checks on a received body (KMZ/ZIP, catalog size, unexpected 304)
            case IOException io -> INVALID_RESPONSE;
            case null, default -> INTERNAL;
        };
    }

    /** "Zeitüberschreitung beim Abruf" / "Download timed out". */
    public LocalizedText text() {
        return WeatherMessages.text("failure." + name());
    }
}
