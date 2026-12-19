package dev.inkboard.spi.web;

import dev.inkboard.spi.person.PersonRef;

/** Numeric ids in URL paths ({@code [1-9][0-9]{0,17}}, the form of every database id of the API). */
public final class PathIds {

    private PathIds() {
    }

    /**
     * The id in {@code text}.
     *
     * @param what the resource for the 404 message, e.g. {@code "Subscription"}
     * @throws ApiError 404 {@code not_found} if {@code text} is no id (such a resource cannot exist)
     */
    public static long require(String text, String what) {
        if (!PersonRef.isValidId(text)) {
            throw ApiError.notFound(what);
        }
        return Long.parseLong(text);
    }
}
