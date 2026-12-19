package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.web.StaticCacheFilter;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The connector's compression settings and the static-file filter must agree on the compressed types. */
class ServerXmlTest {

    @Test
    void theConnectorCompressesExactlyTheTypesTheStaticCacheFilterSendsWeakEtagsFor() throws Exception {
        assertThat(Files.readString(ServerXml.FILE)).contains("compression=\"on\"");
        assertThat(List.of(ServerXml.compressibleMimeTypes().split(",")))
                .containsExactlyInAnyOrderElementsOf(StaticCacheFilter.COMPRESSIBLE)
                .doesNotContain("image/png");
    }
}
