package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.storage.ModuleFiles;
import dev.inkboard.spi.target.TargetDirectory;
import dev.inkboard.spi.target.TargetInfo;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** The core's side of the module SPI added in M3: targets for modules, module files, target id in the render context. */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class ModuleSpiComponentTest extends ComponentTestBase {

    @Inject
    private TargetDirectory directory;

    @Inject
    private ModuleFiles files;

    @Inject
    private TargetService targets;

    @Inject
    private RenderService render;

    @Inject
    private SecretCipher cipher;

    @Test
    void modulesSeeTheTargetsWithLocationZoneAndLocale() {
        TargetData lauffen = new TargetData("Lauffen", 1072, 1448, 0, 16, "en-GB", "Europe/Berlin", 49.07, 9.15, 300,
                true, "bottom-right", false);
        TargetEntity located = targets.createTarget(lauffen, cipher.encrypt("token-a"));
        TargetEntity plain = targets.createTarget(TargetData.defaults("Küche"), cipher.encrypt("token-b"));
        try {
            TargetInfo info = directory.target(located.getId()).orElseThrow();
            assertThat(info.name()).isEqualTo("Lauffen");
            assertThat(info.latitude()).isEqualTo(49.07);
            assertThat(info.longitude()).isEqualTo(9.15);
            assertThat(info.zone()).isEqualTo(ZoneId.of("Europe/Berlin"));
            assertThat(info.locale().getLanguage()).isEqualTo("en");
            assertThat(directory.target(plain.getId()).orElseThrow().hasLocation()).isFalse();
            assertThat(directory.targets()).extracting(TargetInfo::name).containsExactly("Küche", "Lauffen");
            assertThat(directory.target("no-such-target")).isEmpty();
            assertThat(directory.target(null)).isEmpty();

            RenderContext ctx = render.context(targets.target(located.getId()));
            assertThat(ctx.targetId()).contains(located.getId());
            assertThat(ctx.target().latitude()).isEqualTo(49.07);
            assertThat(RenderService.context(lauffen, null, null, null, java.time.Clock.systemUTC()).targetId())
                    .isEmpty();
        } finally {
            targets.deleteTarget(located.getId());
            targets.deleteTarget(plain.getId());
        }
    }

    @Test
    void everyModuleGetsItsOwnDirectoryInTheDataDirectory() {
        Path weather = files.directory("weather");
        assertThat(weather).isEqualTo(DATA_DIR.resolve("weather"));
        assertThat(Files.isDirectory(weather)).isTrue();
        assertThat(files.directory("weather")).isEqualTo(weather);
        assertThatThrownBy(() -> files.directory("../etc")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> files.directory("Weather")).isInstanceOf(IllegalArgumentException.class);
    }
}
