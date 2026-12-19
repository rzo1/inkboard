package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.weather.TestFixtures;
import dev.inkboard.weather.component.TestDoubles;
import dev.inkboard.weather.component.WeatherComponentBase;
import dev.inkboard.weather.widget.WeatherData;
import dev.inkboard.weather.widget.WeatherLookup;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Properties;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Regression test: after a restart the station
 * catalog that is cached in {@code <data dir>/weather} is only read by the first scheduler tick (5 s after the
 * start, and only once that tick runs). Until then every Kindle request for a target that uses its nearest
 * station renders "station list missing", although the last known state is on disk (project rule: "Caches return
 * the last known state immediately"). The image then stays on the device for a whole refresh interval.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CachedCatalogAtStartupAdversaryComponentTest extends WeatherComponentBase {

    @Inject
    private WeatherLookup lookup;

    @Override
    protected int[] schedulerSeconds() {
        return new int[] {3600, 3600};
    }

    @Override
    public Properties configuration() throws IOException {
        Properties p = super.configuration();
        // the data dir of a previous run: catalog already downloaded
        Files.write(Files.createDirectories(dataDir.resolve("weather")).resolve("mosmix_stationskatalog.cfg"),
                TestFixtures.bytes(TestFixtures.CATALOG));
        return p;
    }

    @Test
    void theCachedCatalogIsUsedByTheFirstRenderAfterARestart() {
        TestDoubles.targets(TestDoubles.target("t-1", "Lauffen", 49.07, 9.15));
        RenderTarget target = new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"),
                49.07, 9.15);
        RenderContext ctx = RenderContext.builder(target).targetId("t-1")
                .clock(Clock.fixed(TestDoubles.now(), ZoneOffset.UTC)).build();

        WeatherData data = lookup.lookup(ctx);

        assertThat(data.problem()).as("cached catalog on disk, but not loaded before the first tick").isNull();
        assertThat(data.station()).isNotNull();
        assertThat(data.station().id()).isEqualTo("Q246");
    }
}
