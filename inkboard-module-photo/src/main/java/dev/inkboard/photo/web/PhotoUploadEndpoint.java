package dev.inkboard.photo.web;

import dev.inkboard.photo.store.PhotoSettings;
import dev.inkboard.spi.web.UploadEndpoint;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;

/** Tells the core's request guard that photo uploads may be as large as the configured limit. */
@ApplicationScoped
public class PhotoUploadEndpoint implements UploadEndpoint {

    public static final String PATH = "/api" + PhotoResource.PATH;

    @Inject
    private PhotoSettings settings;

    @Override
    public String path() {
        return PATH;
    }

    @Override
    public long maxBytes() {
        return settings.values().maxUploadBytes();
    }

    /** 25 MB over a slow phone uplink: generous, but bounded. */
    @Override
    public Duration deadline() {
        return Duration.ofSeconds(180);
    }
}
