package dev.inkboard.app.gallery;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.app.gallery.FinalGallery.Rendered;
import dev.inkboard.app.gallery.FinalShots.Shot;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Normal build: every picture of the final gallery renders through the production renderer and passes the Kindle
 * checks (size, 8-bit gray, at most 16 palette values, rotation); the curated set covers what M9 asks for; a
 * render is deterministic. Writes nothing ({@link FinalGalleryRender} does).
 */
class FinalGalleryTest {

    @Test
    void everyPicturePassesTheKindleChecks() {
        List<String> problems = new ArrayList<>();
        for (Shot shot : FinalShots.all()) {
            problems.addAll(FinalGallery.check(FinalGallery.render(shot)));
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void theCuratedSetIsComplete() {
        List<Shot> shots = FinalShots.all();
        assertThat(shots).extracting(Shot::name).doesNotHaveDuplicates();

        // every widget type alone in three sizes
        Map<String, Long> alone = shots.stream().filter(s -> s.section().equals(FinalShots.ALONE))
                .collect(Collectors.groupingBy(s -> s.widgets().get(0).type(), Collectors.counting()));
        assertThat(alone.keySet()).containsExactlyInAnyOrderElementsOf(FinalDemo.widgets(FinalDemo.Data.NORMAL,
                FinalDemo.EVENING).stream().map(dev.inkboard.spi.WidgetType::id).toList());
        assertThat(alone).allSatisfy((type, count) -> assertThat(count).isEqualTo(3));

        // four pages, each portrait and landscape, German and English
        Set<String> pages = new HashSet<>();
        for (Shot shot : shots) {
            if (shot.section().equals(FinalShots.PAGES)) {
                pages.add(shot.group() + "/" + shot.landscape() + "/" + shot.locale());
            }
        }
        assertThat(pages).hasSize(4 * 2 * 2);

        assertThat(shots.stream().filter(s -> s.section().equals(FinalShots.EDGE)).map(Shot::group).distinct())
                .contains("Very long titles", "Umlauts", "Empty data", "Stale data marker", "Provider error box",
                        "Battery low", "Footer on and off", "Symbols ♥ ★ ☀", "Household list", "Guest Wi-Fi");
        assertThat(shots).anyMatch(s -> !s.footer().enabled()).anyMatch(s -> s.footer().enabled());

        // playlist date ranges (2026-12-19): the visit day, German and English
        assertThat(shots.stream().filter(s -> s.section().equals(FinalShots.PLAYLIST)).map(Shot::locale))
                .containsExactlyInAnyOrder("de-DE", "en-GB");
    }

    @Test
    void renderingIsDeterministic() {
        Shot shot = FinalShots.all().stream().filter(s -> s.name().equals("page-morning-landscape-de")).findFirst()
                .orElseThrow();
        Rendered first = FinalGallery.render(shot);
        Rendered second = FinalGallery.render(shot);
        assertThat(second.png()).isEqualTo(first.png());
    }

    @Test
    void theWifiPicturesCarryAReadableGuestCode() throws Exception {
        for (Shot shot : FinalShots.all()) {
            if (!shot.name().startsWith("edge-wifi-") && !shot.name().startsWith("alone-wifi-qr-")) {
                continue;
            }
            byte[] png = FinalGallery.render(shot).png();
            String text = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(
                    new BufferedImageLuminanceSource(ImageIO.read(new ByteArrayInputStream(png))))),
                    Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE)).getText();
            assertThat(text).as(shot.name()).isEqualTo("WIFI:T:WPA;S:Inkboard-Gast;P:Sonnenschein-2026;;");
        }
    }
}
