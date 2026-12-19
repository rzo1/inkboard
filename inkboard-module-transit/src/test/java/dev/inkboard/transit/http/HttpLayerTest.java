package dev.inkboard.transit.http;

import dev.inkboard.spi.net.OutboundHttp;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** No sockets: only the parts of the HTTP layer that work without a server. */
class HttpLayerTest {

    @Test
    void guardAcceptsHttpAndHttpsOnly() {
        OutboundUrlGuard guard = OutboundUrlGuard.httpOnly();
        guard.check(URI.create("https://www.efa-bw.de/nvbw"));
        guard.check(URI.create("HTTP://example.org/x"));
        for (String bad : new String[]{"ftp://example.org/", "file:///etc/passwd", "jar:file:/x!/y",
                "https://user:pw@example.org/", "mailto:a@b.c", "/relative"}) {
            assertThatThrownBy(() -> guard.check(URI.create(bad))).as(bad)
                    .isInstanceOfSatisfying(TransitProviderException.class,
                            e -> assertThat(e.kind()).isEqualTo(Kind.URL_REJECTED));
        }
    }

    @Test
    void clientChecksTheGuardBeforeAnyConnection() {
        try (GuardedTransitHttpClient client = TestHttpClients.defaults()) {
            assertThatThrownBy(() -> client.send(HttpRequestData.get(URI.create("file:///etc/passwd"), Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class,
                            e -> assertThat(e.kind()).isEqualTo(Kind.URL_REJECTED));
        }
        try (GuardedTransitHttpClient client = TestHttpClients.withGuard(
                new UrlGuard(UrlGuardPolicy.PUBLIC_ONLY, TestHttpClients.LITERALS_ONLY), Duration.ofSeconds(1),
                Duration.ofSeconds(1), 1024)) {
            assertThatThrownBy(() -> client.send(HttpRequestData.get(URI.create("https://10.0.0.1/"), Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                        assertThat(e.kind()).isEqualTo(Kind.URL_REJECTED);
                        assertThat(e).hasMessageContaining("private network");
                    });
        }
    }

    @Test
    void requestCarriesGzipTheLimitsNoRedirectsAndOwnHeadersAsSecrets() {
        try (GuardedTransitHttpClient client = TestHttpClients.defaults()) {
            OutboundRequest r = client.toRequest(HttpRequestData.postJson(URI.create("https://example.org/departures"),
                    Map.of("DB-Client-ID", "c", "Accept", "application/json"), "{}"));
            assertThat(r.method()).isEqualTo("POST");
            assertThat(r.header("Accept-Encoding")).isEqualTo("gzip");
            assertThat(r.header("Content-Type")).isEqualTo("application/json");
            assertThat(r.header("DB-Client-ID")).isEqualTo("c");
            assertThat(r.secretHeaders()).containsExactly("db-client-id");
            assertThat(r.timeout()).isEqualTo(GuardedTransitHttpClient.DEFAULT_REQUEST_TIMEOUT);
            assertThat(r.maxBodyBytes()).isEqualTo(GuardedTransitHttpClient.DEFAULT_MAX_BODY_BYTES);
            assertThat(r.maxRedirects()).isEqualTo(OutboundRequest.RETURN_REDIRECTS);
            assertThat(r.body()).asString().isEqualTo("{}");
        }
        assertThat(OutboundHttp.USER_AGENT).doesNotContain("@").doesNotContain("http");
    }

    @Test
    void invalidHeaderValueIsReportedWithoutTheValue() {
        try (GuardedTransitHttpClient client = TestHttpClients.defaults()) {
            assertThatThrownBy(() -> client.send(HttpRequestData.get(URI.create("http://127.0.0.1:9/"),
                    Map.of("X-Api-Key", "SECRET-1\r\nX-Injected: 1"))))
                    .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                        assertThat(e.kind()).isEqualTo(Kind.NOT_CONFIGURED);
                        assertThat(e.getMessage()).contains("X-Api-Key").doesNotContain("SECRET-1");
                        assertThat(e).hasNoCause();
                    });
        }
    }

    @Test
    void failuresOfTheSharedClientAreMappedAndKeepNoQuery() {
        Map<OutboundHttpException.Kind, Kind> expected = Map.of(OutboundHttpException.Kind.BLOCKED, Kind.URL_REJECTED,
                OutboundHttpException.Kind.TOO_LARGE, Kind.TOO_LARGE,
                OutboundHttpException.Kind.INVALID_REQUEST, Kind.NOT_CONFIGURED,
                OutboundHttpException.Kind.INVALID_RESPONSE, Kind.PARSE,
                OutboundHttpException.Kind.ABORTED, Kind.NETWORK, OutboundHttpException.Kind.TIMEOUT, Kind.NETWORK,
                OutboundHttpException.Kind.INTERRUPTED, Kind.NETWORK, OutboundHttpException.Kind.NETWORK, Kind.NETWORK,
                OutboundHttpException.Kind.REDIRECT, Kind.NETWORK);
        assertThat(expected.keySet()).containsExactlyInAnyOrder(OutboundHttpException.Kind.values());
        expected.forEach((kind, mapped) -> assertThat(GuardedTransitHttpClient.translate(
                new OutboundHttpException(kind, "GET https://efa.example.org:8443/…")).kind()).as(kind.name())
                .isEqualTo(mapped));
        assertThat(OutboundRequest.get(URI.create("https://efa.example.org:8443/json/XML_DM_REQUEST?key=secret"))
                .target()).isEqualTo("GET https://efa.example.org:8443/…");
    }

    @Test
    void byteOrderMarkIsRemoved() {
        byte[] withBom = "﻿{}".getBytes(StandardCharsets.UTF_8);
        assertThat(new HttpResponseData(200, null, withBom).bodyAsString()).isEqualTo("{}");
    }

    @Test
    void secretsCheck() {
        assertThat(dev.inkboard.transit.provider.Secrets.problem("key", "abc-DEF_123.~")).isEmpty();
        assertThat(dev.inkboard.transit.provider.Secrets.problem("key", null)).isEmpty();
        assertThat(dev.inkboard.transit.provider.Secrets.problem("key", "a\tb")).isPresent();
        assertThat(dev.inkboard.transit.provider.Secrets.problem("key", "schlüssel")).isPresent();
        assertThatThrownBy(() -> dev.inkboard.transit.provider.Secrets.requireValidHeaderValue("API key", "TOP\nSECRET"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("API key").hasMessageNotContaining("TOP").hasMessageNotContaining("SECRET");
    }

    @Test
    void invalidClientSettingsAreRejected() {
        assertThatThrownBy(() -> TestHttpClients.loopback(Duration.ofSeconds(1), Duration.ofSeconds(1), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TestHttpClients.loopback(Duration.ofSeconds(1), Duration.ZERO, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void responseHelpers() {
        HttpResponseData r = new HttpResponseData(204, null, null);
        assertThat(r.isSuccess()).isTrue();
        assertThat(r.bodyAsString()).isEmpty();
        assertThat(new HttpResponseData(301, null, new byte[0]).isSuccess()).isFalse();
    }
}
