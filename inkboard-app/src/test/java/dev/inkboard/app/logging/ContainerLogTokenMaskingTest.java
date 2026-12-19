package dev.inkboard.app.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.function.Consumer;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.jupiter.api.Test;

/**
 * The container {@code log4j2.xml} masks {@code token=} values in the message and in the whole throwable (stack
 * trace incl. causes), independent of the logger level: whatever logs a Kindle URL, the token never reaches the
 * console. Also pins that the throwable is written exactly once (the layout must not append it a second time,
 * unmasked).
 */
class ContainerLogTokenMaskingTest {

    private static final String TOKEN = "3Ayj8s_pwI5rpcsG038wU2jkKC55YYUdzMR-LajzAZQ";

    private static String log(Consumer<Logger> action) {
        Path config = Path.of("src/main/tomee/conf/log4j2.xml").toAbsolutePath();
        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        LoggerContext context = new LoggerContext("token-masking", null, config.toUri());
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            context.start();
            action.accept(context.getLogger("dev.inkboard.test.Masking"));
        } finally {
            context.stop();
            System.setOut(originalOut);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void tokenInTheMessageIsMasked() {
        String out = log(l -> l.warn("fetch /api/targets/x/image.png?battery=50&token=" + TOKEN + "&fw=5.16 failed"));
        assertThat(out).doesNotContain(TOKEN).contains("&token=***&fw=5.16 failed").contains("?battery=50");
    }

    @Test
    void tokenInTheThrowableAndItsCauseIsMaskedAndTheTraceIsWrittenOnce() {
        RuntimeException error = new RuntimeException("outer [/image.png?token=" + TOKEN + "]",
                new IllegalStateException("inner /image.png?x=1&token=" + TOKEN + " end"));
        String out = log(l -> l.error("request failed", error));
        assertThat(out).doesNotContain(TOKEN)
                .contains("outer [/image.png?token=***]")
                .contains("inner /image.png?x=1&token=*** end")
                .contains("at dev.inkboard.app.logging.ContainerLogTokenMaskingTest");
        assertThat(out.split("java.lang.RuntimeException: outer", -1)).as("the trace appears exactly once").hasSize(2);
    }

    @Test
    void tomcatConnectorParseErrorsAreBelowTheConfiguredLevel() {
        Path config = Path.of("src/main/tomee/conf/log4j2.xml").toAbsolutePath();
        LoggerContext context = new LoggerContext("coyote-level", null, config.toUri());
        try {
            context.start();
            assertThat(context.getLogger("org.apache.coyote.http11.Http11Processor").isInfoEnabled()).isFalse();
            assertThat(context.getLogger("org.apache.coyote.http11.Http11Processor").isWarnEnabled()).isTrue();
            assertThat(context.getLogger("org.apache.coyote.http11.Http11InputBuffer").isInfoEnabled()).isFalse();
            // the connector lifecycle stays visible (docker-check's shutdown evidence)
            assertThat(context.getLogger("org.apache.coyote.http11.Http11NioProtocol").isInfoEnabled()).isTrue();
        } finally {
            context.stop();
        }
    }
}
