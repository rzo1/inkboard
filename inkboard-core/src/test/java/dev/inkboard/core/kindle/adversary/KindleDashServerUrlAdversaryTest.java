package dev.inkboard.core.kindle.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import org.junit.jupiter.api.Test;

/**
 * Adversary M8 round 1: the {@code ?server=} URL of the kindle-dash package must be a URL the Kindle can use. A port
 * outside 1-65535 is accepted today and lands in the generated fetch script, which then can never connect.
 */
class KindleDashServerUrlAdversaryTest {

    private static Throwable serverUrl(String server) throws Exception {
        Class<?> resource = Class.forName("dev.inkboard.core.kindle.KindleDashResource");
        Method method = resource.getDeclaredMethod("serverUrl", String.class, URI.class);
        method.setAccessible(true);
        try {
            Object result = method.invoke(null, server, URI.create("http://localhost:8080/api/"));
            return new AssertionError("accepted as " + result);
        } catch (InvocationTargetException e) {
            return e.getCause();
        }
    }

    @Test
    void portsOutsideTheTcpRangeAreRefused() throws Exception {
        for (String bad : new String[] {"http://truenas:99999", "http://truenas:0", "http://truenas:65536"}) {
            assertThat(serverUrl(bad)).as(bad).isNotInstanceOf(AssertionError.class)
                    .hasMessageContaining("server");
        }
    }
}
