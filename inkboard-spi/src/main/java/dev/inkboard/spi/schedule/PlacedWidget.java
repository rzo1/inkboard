package dev.inkboard.spi.schedule;

import jakarta.json.JsonObject;
import java.util.Objects;

/**
 * A widget instance on one of a target's enabled pages, as a {@link RefreshWindowSource} sees it.
 *
 * @param typeId the widget type id, for example {@code transit.departures}
 * @param config the stored configuration as saved by the editor (fields may be missing: apply the widget's
 *               defaults; never trust it more than the widget does when it renders); empty if unreadable
 */
public record PlacedWidget(String typeId, JsonObject config) {

    public PlacedWidget {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(config, "config");
    }
}
