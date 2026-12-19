package dev.inkboard.app.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.jupiter.api.Test;

/**
 * Project rule: "Log4j2: console appender (Docker), sensible levels, <b>no secrets in logs</b>". The Kindle token
 * travels in the query string ({@code /api/targets/{id}/image.png?token=...}); the access log is configured with
 * {@code %U} (path only) for exactly that reason.
 *
 * <p>But when a request target contains a character Tomcat refuses (RFC 7230/3986, e.g. {@code |}, {@code {},
 * {@code ^}, a raw space or quote from a hand-written or third-party fetch URL), Tomcat's
 * {@code org.apache.coyote.http11.Http11Processor} logs the first such error of the JVM at <b>INFO</b> with the
 * complete request target, query string included. Reproduced against {@code scripts/run-local.sh} (same
 * {@code conf/log4j2.xml} as the Docker image):
 *
 * <pre>
 * printf 'GET /api/targets/&lt;id&gt;/image.png?token=&lt;TOKEN&gt;&amp;fw=5.16|x HTTP/1.1\r\nHost: x\r\n\r\n' | nc 127.0.0.1 8080
 *
 * INFO  [http-nio-8080-exec-16] o.a.c.h.Http11Processor - Error parsing HTTP request header
 *  Note: further occurrences of HTTP request parsing errors will be logged at DEBUG level.
 * java.lang.IllegalArgumentException: Invalid character found in the request target
 *   [/api/targets/c24f.../image.png?token=3Ayj8s_pwI5rpcsG038wU2jkKC55YYUdzMR-LajzAZQ&amp;fw=5.16|x ]. ...
 * </pre>
 *
 * The device token ends up in {@code docker logs}. This test feeds exactly that log event through the container's
 * {@code log4j2.xml} and expects the token not to be written. Root-cause fix: in {@code log4j2.xml} either mask
 * {@code token=} values in the layout (e.g. a {@code replace} / {@code RegexReplacement} of
 * {@code ([?&]token=)[^&\s\]]+} on message and throwable) or raise {@code org.apache.coyote} to WARN, and pin it.
 */
class M9TokenInTomcatParseErrorLogAdversaryTest {

    private static final String TOKEN = "3Ayj8s_pwI5rpcsG038wU2jkKC55YYUdzMR-LajzAZQ";

    @Test
    void tomcatRequestParseErrorDoesNotWriteTheKindleTokenToTheConsole() {
        Path config = Path.of("src/main/tomee/conf/log4j2.xml").toAbsolutePath();
        assertThat(config).isRegularFile();

        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        LoggerContext context = new LoggerContext("m9-token-adversary", null, config.toUri());
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            context.start();
            // what Tomcat's Http11Processor logs (through JUL -> log4j-jul) for the first malformed request line
            IllegalArgumentException parseError = new IllegalArgumentException(
                    "Invalid character found in the request target [/api/targets/c24f756c-734a-4b8c-be63-d11fd33a1556"
                            + "/image.png?token=" + TOKEN + "&fw=5.16|x ]. The valid characters are defined in RFC 7230"
                            + " and RFC 3986");
            context.getLogger("org.apache.coyote.http11.Http11Processor").info(
                    "Error parsing HTTP request header\n Note: further occurrences of HTTP request parsing errors will"
                            + " be logged at DEBUG level.", parseError);
        } finally {
            context.stop();
            System.setOut(originalOut);
        }

        String output = captured.toString(StandardCharsets.UTF_8);
        assertThat(output).as("the console output of the container log configuration").doesNotContain(TOKEN);
    }
}
