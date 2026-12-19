package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

/** E2E: failed logins are rate limited per client; while limited, even the right password is refused. */
class LoginRateLimitIT {

    @Test
    void theSixthAttemptWithinFiveMinutesIsRefusedWith429() throws Exception {
        try (EmbeddedInkboard server = EmbeddedInkboard.start()) {
            ApiClient client = server.client();
            for (int i = 0; i < 5; i++) {
                assertThat(client.login("wrong-" + i).statusCode()).isEqualTo(401);
            }

            HttpResponse<String> limited = client.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD);

            assertThat(limited.statusCode()).isEqualTo(429);
            assertThat(ApiClient.json(limited).getString("code")).isEqualTo("rate_limited");
            assertThat(limited.headers().firstValue("Retry-After").map(Long::parseLong).orElse(0L))
                    .isBetween(1L, 300L);
            assertThat(server.output()).contains("Failed admin login from").doesNotContain("wrong-0");
        }
    }
}
