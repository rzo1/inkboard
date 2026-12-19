package dev.inkboard.core.web;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

/**
 * Strong ETags from the content of the static web-app files: {@code "<base64url(SHA-256)>"}, computed once per path
 * and kept in memory. The WAR is immutable at runtime (unpacked read-only in the Docker image), so a path's content
 * never changes while the application runs; a new release is a new start with an empty map. Only paths that exist
 * are cached, so the map is bounded by the number of files in the WAR.
 */
final class ContentEtags {

    /** Opens a resource of the web application, or returns null if there is no such file. */
    @FunctionalInterface
    interface Resources {
        InputStream open(String path) throws IOException;
    }

    private final Resources resources;
    private final ConcurrentMap<String, String> etags = new ConcurrentHashMap<>();

    ContentEtags(Resources resources) {
        this.resources = resources;
    }

    /** The ETag of the file at {@code path}, empty if there is no such file. */
    Optional<String> etag(String path) {
        String known = etags.get(path);
        if (known != null) {
            return Optional.of(known);
        }
        String computed;
        try (InputStream in = resources.open(path)) {
            if (in == null) {
                return Optional.empty();
            }
            computed = of(in);
        } catch (IOException e) {
            return Optional.empty();
        }
        String previous = etags.putIfAbsent(path, computed);
        return Optional.of(previous != null ? previous : computed);
    }

    /** The strong ETag of the given bytes. */
    static String of(byte[] content) {
        MessageDigest digest = sha256();
        return quote(digest.digest(content));
    }

    static String of(InputStream in) throws IOException {
        MessageDigest digest = sha256();
        byte[] buffer = new byte[16 * 1024];
        for (int n; (n = in.read(buffer)) > 0; ) {
            digest.update(buffer, 0, n);
        }
        return quote(digest.digest());
    }

    /**
     * RFC 9110 13.1.2: does an {@code If-None-Match} header value match {@code etag}? {@code *} matches; otherwise a
     * comma-separated list of entity tags compared weakly (a {@code W/} prefix is ignored on both sides).
     */
    static boolean noneMatchHits(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null) {
            return false;
        }
        String trimmed = ifNoneMatch.trim();
        if (trimmed.equals("*")) {
            return true;
        }
        String wanted = opaque(etag);
        for (String candidate : trimmed.split(",")) {
            if (opaque(candidate.trim()).equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    private static String opaque(String tag) {
        return tag.startsWith("W/") ? tag.substring(2) : tag;
    }

    private static String quote(byte[] hash) {
        return '"' + Base64.getUrlEncoder().withoutPadding().encodeToString(hash) + '"';
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is mandatory in every JDK", e);
        }
    }

    /** For tests: the resource opener as a plain function. */
    static ContentEtags from(Function<String, InputStream> open) {
        return new ContentEtags(open::apply);
    }
}
