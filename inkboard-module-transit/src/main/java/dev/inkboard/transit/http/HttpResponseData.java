package dev.inkboard.transit.http;

import java.nio.charset.StandardCharsets;

/**
 * A received HTTP response with an already size-limited and decompressed body.
 *
 * @param status      HTTP status code
 * @param contentType value of the {@code Content-Type} header, may be {@code null}
 * @param body        response body, never {@code null}
 */
public record HttpResponseData(int status, String contentType, byte[] body) {

    public HttpResponseData {
        body = body == null ? new byte[0] : body;
    }

    public boolean isSuccess() {
        return status >= 200 && status < 300;
    }

    /** Body as UTF-8 text (all providers used here answer in UTF-8 JSON), without a leading byte order mark. */
    public String bodyAsString() {
        String s = new String(body, StandardCharsets.UTF_8);
        return !s.isEmpty() && s.charAt(0) == '﻿' ? s.substring(1) : s;
    }
}
