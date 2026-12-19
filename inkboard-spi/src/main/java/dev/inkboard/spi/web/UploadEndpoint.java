package dev.inkboard.spi.web;

import java.time.Duration;

/**
 * A module endpoint that takes request bodies larger than the JSON limit ({@link JsonRequests#MAX_BYTES}), for
 * example a photo upload. Implemented as a CDI bean by the module; the core's request guard asks every such bean
 * before it reads a body.
 *
 * <p>The guard applies the larger limit only to {@code POST} requests with a valid admin session whose path (below
 * the application context, e.g. {@code /api/admin/photo/photos}) equals {@link #path()}; everything else keeps the
 * normal limits. Large bodies are still read completely into memory by the guard (one deadline over the whole body,
 * see the guard), but on their own small pool of buffering permits, so uploads cannot starve normal requests.
 */
public interface UploadEndpoint {

    /** The exact request path below the context, starting with {@code /api/}. */
    String path();

    /** Largest accepted body in bytes, asked per request (may come from the module's settings). */
    long maxBytes();

    /** Deadline for receiving the whole body. */
    default Duration deadline() {
        return Duration.ofSeconds(120);
    }
}
