package dev.inkboard.photo.convert;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedExecutorService;
import jakarta.enterprise.context.ApplicationScoped;

/** The application's {@link PhotoConversions}: one cache, precomputation on the container's managed executor. */
@ApplicationScoped
public class PhotoConversionService {

    @Resource
    private ManagedExecutorService executor;

    private PhotoConversions conversions;

    @PostConstruct
    void init() {
        conversions = new PhotoConversions(PhotoConversions.DEFAULT_CACHE_BYTES, executor);
    }

    public PhotoConversions conversions() {
        return conversions;
    }
}
