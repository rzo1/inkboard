package dev.inkboard.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The decisions of {@link StaticCacheFilter} that go with the connector's HTTP compression. */
class StaticCacheFilterTest {

    private static boolean accepts(String... headers) {
        return StaticCacheFilter.acceptsGzip(Collections.enumeration(List.of(headers)));
    }

    @Test
    void gzipIsAcceptedWhenListedWithAPositiveQuality() {
        assertThat(accepts("gzip, deflate, br, zstd")).isTrue();
        assertThat(accepts("br;q=1.0, GZIP;q=0.5")).isTrue();
        assertThat(accepts("deflate", "gzip")).isTrue();

        assertThat(accepts()).isFalse();
        assertThat(accepts("identity")).isFalse();
        assertThat(accepts("br, deflate")).isFalse();
        assertThat(accepts("gzip;q=0")).isFalse();
        assertThat(accepts("gzip;q=0.000")).isFalse();
        assertThat(accepts("gzip;q=nonsense")).isFalse();
        // like Tomcat's CompressionConfig: a wildcard does not count
        assertThat(accepts("*")).isFalse();
        assertThat(StaticCacheFilter.acceptsGzip(null)).isFalse();
    }

    @Test
    void theCompressibleTypesAreTextLikeAndIgnoreParameters() {
        assertThat(StaticCacheFilter.compressible("text/javascript")).isTrue();
        assertThat(StaticCacheFilter.compressible("text/css;charset=UTF-8")).isTrue();
        assertThat(StaticCacheFilter.compressible("Application/JSON")).isTrue();
        assertThat(StaticCacheFilter.compressible("image/svg+xml")).isTrue();
        assertThat(StaticCacheFilter.compressible("application/manifest+json")).isTrue();

        assertThat(StaticCacheFilter.compressible("image/png")).isFalse();
        assertThat(StaticCacheFilter.compressible("font/woff2")).isFalse();
        assertThat(StaticCacheFilter.compressible("application/octet-stream")).isFalse();
        assertThat(StaticCacheFilter.compressible(null)).isFalse();
    }
}
