package dev.inkboard.weather.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.http.FetchException;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/** Failed DWD downloads get a category with a German and an English status page text. */
class WeatherFailureTest {

    @Test
    void failuresAreCategorized() {
        assertThat(WeatherFailure.of(new FetchException("GET x did not complete within PT30S", new TimeoutException())))
                .isEqualTo(WeatherFailure.TIMEOUT);
        assertThat(WeatherFailure.of(new FetchException("x", new HttpTimeoutException("headers"))))
                .isEqualTo(WeatherFailure.TIMEOUT);
        assertThat(WeatherFailure.of(new FetchException("HTTP 503 for x", 503))).isEqualTo(WeatherFailure.HTTP_STATUS);
        assertThat(WeatherFailure.of(new FetchException("Response of x is too large", 200)))
                .isEqualTo(WeatherFailure.TOO_LARGE);
        assertThat(WeatherFailure.of(new FetchException("GET x failed: refused", new java.net.ConnectException())))
                .isEqualTo(WeatherFailure.NETWORK);
        assertThat(WeatherFailure.of(new IOException("catalog has only 3 stations")))
                .isEqualTo(WeatherFailure.INVALID_RESPONSE);
        assertThat(WeatherFailure.of(new IllegalStateException("bug"))).isEqualTo(WeatherFailure.INTERNAL);
        assertThat(WeatherFailure.of(null)).isEqualTo(WeatherFailure.INTERNAL);
    }

    @Test
    void everyCategoryHasAGermanAndAnEnglishText() {
        for (WeatherFailure failure : WeatherFailure.values()) {
            String german = failure.text().get(Locale.GERMAN);
            String english = failure.text().get(Locale.ENGLISH);
            assertThat(german).as(failure.name()).isNotBlank().doesNotStartWith("failure.").isNotEqualTo(english);
            assertThat(english).as(failure.name()).isNotBlank().doesNotStartWith("failure.");
        }
    }

    @Test
    void theCacheKeepsTheCategoryOfTheLastFailure() {
        ForecastSnapshot snapshot = new ForecastSnapshot(java.util.Optional.empty(), ForecastSnapshot.Status.MISSING,
                null, java.time.Instant.EPOCH, "boom", false, WeatherFailure.TIMEOUT);
        assertThat(snapshot.lastFailure()).isEqualTo(WeatherFailure.TIMEOUT);
        assertThat(new ForecastSnapshot(java.util.Optional.empty(), ForecastSnapshot.Status.MISSING, null, null, null,
                false).lastFailure()).isNull();
    }
}
