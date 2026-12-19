package dev.inkboard.transit.config;

import java.net.URI;
import java.util.Optional;

/** The kinds of departure providers the module can talk to. */
public enum ProviderKind {

    /** EFA (Mentz) rapidJSON: EFA-BW (default), VVS, official MobiData BW EFA-JSON-API. Trains and buses. */
    EFA("efa", URI.create("https://www.efa-bw.de/nvbw")),
    /** DB OpenBoards (DB API Marketplace): rail only, needs client id and API key, no stop search. */
    OPENBOARDS("openboards", URI.create("https://apis.deutschebahn.com/db-api-marketplace/apis/open-boards/v1"));

    private final String wireName;
    private final URI defaultBaseUrl;

    ProviderKind(String wireName, URI defaultBaseUrl) {
        this.wireName = wireName;
        this.defaultBaseUrl = defaultBaseUrl;
    }

    public String wireName() {
        return wireName;
    }

    public URI defaultBaseUrl() {
        return defaultBaseUrl;
    }

    public static Optional<ProviderKind> parse(String text) {
        for (ProviderKind kind : values()) {
            if (kind.wireName.equals(text)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
