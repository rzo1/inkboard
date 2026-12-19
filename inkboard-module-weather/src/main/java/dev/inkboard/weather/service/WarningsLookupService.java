package dev.inkboard.weather.service;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.weather.warnings.LocationKey;
import dev.inkboard.weather.widget.WarningsData;
import dev.inkboard.weather.widget.WarningsLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;

/**
 * The render path's view of the warnings: the state of the target's rounded location from memory (or its cache
 * file on the first use after a start). Never fetches, never waits for a fetch; whether the location is fetched at
 * all comes from the scheduler's last check (memory only).
 */
@ApplicationScoped
public class WarningsLookupService implements WarningsLookup {

    @Inject
    private WarningsService warnings;

    @Inject
    private WarningsSettings settings;

    @Inject
    private WarningsScheduler scheduler;

    @Override
    public WarningsData lookup(RenderContext ctx) {
        RenderTarget target = ctx.target();
        Optional<LocationKey> location = LocationKey.of(target.latitude(), target.longitude());
        if (location.isEmpty()) {
            return WarningsData.noLocation();
        }
        return WarningsData.of(warnings.state(location.get()), WarningsSettings.staleAfter(settings.cachedInterval()),
                scheduler.covers(location.get()));
    }
}
