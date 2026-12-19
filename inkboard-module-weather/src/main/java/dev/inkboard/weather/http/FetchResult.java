package dev.inkboard.weather.http;

import java.util.Objects;

/** Outcome of a successful HTTP fetch: either a new body or "not modified since the given validators". */
public sealed interface FetchResult permits FetchResult.Body, FetchResult.NotModified {

    /** Validators to remember for the next conditional request. */
    CacheValidators validators();

    /** HTTP 200 with the complete body (already size-checked). */
    record Body(byte[] content, CacheValidators validators) implements FetchResult {
        public Body {
            content = Objects.requireNonNull(content, "content").clone();
            validators = validators == null ? CacheValidators.NONE : validators;
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }

    /** HTTP 304: the cached copy is still current. */
    record NotModified(CacheValidators validators) implements FetchResult {
        public NotModified {
            validators = validators == null ? CacheValidators.NONE : validators;
        }
    }
}
