package dev.inkboard.spi.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;

class CausesTest {

    @Test
    void walksTheChainOutermostFirst() {
        IOException io = new IOException("io");
        RuntimeException outer = new RuntimeException(new IllegalStateException(io));

        assertThat(Causes.chain(outer)).hasSize(3).first().isSameAs(outer);
        assertThat(Causes.find(outer, IOException.class)).containsSame(io);
        assertThat(Causes.has(outer, IllegalArgumentException.class, IOException.class)).isTrue();
        assertThat(Causes.find(outer, IllegalArgumentException.class)).isEmpty();
        assertThat(Causes.chain(null)).isEmpty();
    }

    @Test
    void endsOnACycle() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);

        assertThat(Causes.chain(a)).containsExactly(a, b);
        assertThat(Causes.find(a, IOException.class)).isEmpty();
    }
}
