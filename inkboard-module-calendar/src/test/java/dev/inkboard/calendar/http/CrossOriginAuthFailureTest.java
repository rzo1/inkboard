package dev.inkboard.calendar.http;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import java.net.URI;
import org.junit.jupiter.api.Test;

/** A 401/403 after a redirect to another origin is a redirect problem, not wrong credentials. */
class CrossOriginAuthFailureTest {

    private static final URI CONFIGURED = URI.create("http://mail.example.org/SOGo/dav/max/Calendar/personal/");

    @Test
    void schemeUpgradeWith401IsARedirectNamingTheFinalOrigin() {
        CalendarFetchException e = CalendarFetchException.forStatus(401, "GET x", CONFIGURED,
                URI.create("https://mail.example.org/SOGo/dav/max/Calendar/personal/"));
        assertThat(e.failure()).isEqualTo(Failure.REDIRECT);
        assertThat(e.status()).isEqualTo(401);
        assertThat(e.getMessage()).contains("https://mail.example.org").doesNotContain("SOGo/dav/max");
    }

    @Test
    void anotherPortOrHostWith403IsARedirectToo() {
        assertThat(CalendarFetchException.forStatus(403, "GET x", CONFIGURED,
                URI.create("http://mail.example.org:8443/x")).failure()).isEqualTo(Failure.REDIRECT);
        assertThat(CalendarFetchException.forStatus(403, "GET x", CONFIGURED,
                URI.create("http://sso.example.org/login")).failure()).isEqualTo(Failure.REDIRECT);
    }

    @Test
    void sameOriginKeepsTheCredentialFailures() {
        URI samePath = URI.create("HTTP://Mail.Example.org:80/SOGo/dav/max/Calendar/other/");
        assertThat(CalendarFetchException.forStatus(401, "GET x", CONFIGURED, samePath).failure())
                .isEqualTo(Failure.UNAUTHORIZED);
        assertThat(CalendarFetchException.forStatus(403, "GET x", CONFIGURED, CONFIGURED).failure())
                .isEqualTo(Failure.FORBIDDEN);
    }

    @Test
    void otherStatusesAfterACrossOriginRedirectKeepTheirMeaning() {
        assertThat(CalendarFetchException.forStatus(404, "GET x", CONFIGURED,
                URI.create("https://mail.example.org/x")).failure()).isEqualTo(Failure.NOT_FOUND);
    }
}
