package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;

/**
 * The packaged WAR ({@code target/inkboard.war}, built before the integration tests) ships the admin UI but none of
 * its development files: no tests, no mock backend, no UI prototype and no Bootstrap JavaScript (the UI uses
 * Bootstrap's CSS only).
 */
class WarContentsIT {

    @Test
    void theWarHasTheAdminUiButNoTestsMocksPrototypesOrBootstrapJavaScript() throws Exception {
        Path war = Path.of("target", "inkboard.war");
        assertThat(war).exists();
        List<String> names;
        try (ZipFile zip = new ZipFile(war.toFile())) {
            // files only: an excluded tree may leave an empty directory entry behind in builds without clean
            names = zip.stream().filter(e -> !e.isDirectory()).map(ZipEntry::getName).toList();
        }
        assertThat(names).contains("index.html", "ui/index.html", "ui/redirect.js", "ui/app.js", "ui/core/router.js",
                "manifest.webmanifest", "sw.js",
                "vendor/bootstrap/css/bootstrap.min.css", "vendor/bootstrap-icons/sprite.svg");
        assertThat(names).filteredOn(n -> n.startsWith("next-native/") || n.startsWith("next-calm/")
                        || n.startsWith("vendor/bootstrap/js/") || n.startsWith("ui/tests/")
                        || n.startsWith("ui/mock/") || n.equals("ui/core/mock.js") || n.startsWith("js/") || n.startsWith("css/")
                        || n.startsWith("i18n/") || n.equals("pwa/manifest.webmanifest")
                        || n.equals("editor/mock-api.js") || n.startsWith("editor/tests/"))
                .isEmpty();
        assertThat(Files.size(war)).isPositive();
    }
}
