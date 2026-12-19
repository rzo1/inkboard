package dev.inkboard.core.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class RequestGuardFilterTest {

    @Test
    void wadlParametersAreFoundInEverySpelling() {
        for (String query : new String[] {"_wadl", "_wadl=1", "a=1&_wadl", "%5Fwadl", "%5fwadl", "_w%61dl",
                "%5Fwadl&_type=json", "_WADL", "x=1;_wadl", "%5F%57ADL="}) {
            assertThat(RequestGuardFilter.hasWadlParameter(query)).as(query).isTrue();
        }
        for (String query : new String[] {"token=_wadl", "a=%5Fwadl", "wadl", "_wadlx", "token=abc&battery=73"}) {
            assertThat(RequestGuardFilter.hasWadlParameter(query)).as(query).isFalse();
        }
    }

    @Test
    void unknownCharsetsAreRecognized() {
        assertThat(RequestGuardFilter.knownCharset(null)).isTrue();
        assertThat(RequestGuardFilter.knownCharset("application/json")).isTrue();
        assertThat(RequestGuardFilter.knownCharset("application/json; charset=UTF-8")).isTrue();
        assertThat(RequestGuardFilter.knownCharset("text/plain; charset=\"iso-8859-1\"")).isTrue();
        assertThat(RequestGuardFilter.knownCharset("text/plain; charset=x-nope")).isFalse();
        assertThat(RequestGuardFilter.knownCharset("text/plain; charset=")).isFalse();
        assertThat(RequestGuardFilter.knownCharset("text/plain; charset=b@d name")).isFalse();
    }

    @Test
    void bodiesAreReadWithinTheLimit() throws Exception {
        long later = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        assertThat(RequestGuardFilter.readBounded(new ByteArrayInputStream(new byte[8192]), 8192, later))
                .hasSize(8192);
        assertThat(RequestGuardFilter.readBounded(new ByteArrayInputStream(new byte[8193]), 8192, later)).isNull();
        assertThat(RequestGuardFilter.readBounded(new ByteArrayInputStream(new byte[0]), 0, later)).isEmpty();
        assertThat(RequestGuardFilter.readBounded(new ByteArrayInputStream(new byte[1]), 0, later)).isNull();
    }

    @Test
    void aSlowBodyRunsIntoTheDeadline() {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);
        InputStream trickle = new InputStream() {
            @Override
            public int read() {
                return 'x';
            }

            @Override
            public int read(byte[] b, int off, int len) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                b[off] = 'x';
                return 1;
            }
        };
        assertThatThrownBy(() -> RequestGuardFilter.readBounded(trickle, 1024 * 1024, deadline))
                .isInstanceOf(RequestGuardFilter.BodyTimeoutException.class);
    }
}
