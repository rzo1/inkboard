package dev.inkboard.transit.model;

import java.net.URI;
import java.util.Objects;

/**
 * Data attribution a provider requires to be shown next to its data.
 *
 * @param source     provider and licence part of the image line, shown verbatim (e.g. "NVBW / EFA-BW, dl-de/by-2-0");
 *                   the widget puts the localized prefix ("Daten:" / "Data:") in front of it
 * @param fullText   text for the web UI / about page
 * @param licenseName license or terms name
 * @param licenseUrl  link to the license or terms; may be {@code null}
 */
public record Attribution(String source, String fullText, String licenseName, URI licenseUrl) {

    public Attribution {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(fullText, "fullText");
        Objects.requireNonNull(licenseName, "licenseName");
    }

    /** The image line with the German prefix (the default locale), e.g. "Daten: NVBW / EFA-BW, dl-de/by-2-0". */
    public String shortText() {
        return "Daten: " + source;
    }
}
