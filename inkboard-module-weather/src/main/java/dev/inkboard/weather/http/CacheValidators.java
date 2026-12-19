package dev.inkboard.weather.http;

/**
 * HTTP cache validators of a previously fetched resource, sent back as {@code If-None-Match} and
 * {@code If-Modified-Since}. Both values are kept verbatim as the server sent them (an HTTP-date is echoed
 * unchanged, as RFC 9110 recommends). Either may be {@code null}.
 */
public record CacheValidators(String etag, String lastModified) {

    /** No validators: the request is unconditional. */
    public static final CacheValidators NONE = new CacheValidators(null, null);

    public CacheValidators {
        etag = blankToNull(etag);
        lastModified = blankToNull(lastModified);
    }

    public boolean isEmpty() {
        return etag == null && lastModified == null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
