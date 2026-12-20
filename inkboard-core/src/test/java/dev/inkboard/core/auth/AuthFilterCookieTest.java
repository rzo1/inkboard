package dev.inkboard.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Lenient fallback of the session cookie for Cookie headers the JAX-RS runtime rejects (verification round 3). */
class AuthFilterCookieTest {

    @Test
    void aMalformedHeaderWithoutTheSessionIsNoSession() {
        assertThat(AuthFilter.sessionCookieValue(List.of(",;;"))).isNull();
        assertThat(AuthFilter.sessionCookieValue(List.of(""))).isNull();
        assertThat(AuthFilter.sessionCookieValue((List<String>) null)).isNull();
        assertThat(AuthFilter.sessionCookieValue(List.of("inkboard_session="))).isNull();
    }

    @Test
    void theSessionNextToAMalformedThirdPartyCookieIsStillFound() {
        assertThat(AuthFilter.sessionCookieValue(List.of(",; foo=bar; inkboard_session=abc123; x"))).isEqualTo("abc123");
        assertThat(AuthFilter.sessionCookieValue(List.of(",", "inkboard_session=\"q1\""))).isEqualTo("q1");
        assertThat(AuthFilter.sessionCookieValue(List.of("xinkboard_session=no; inkboard_sessionx=no"))).isNull();
    }
}
