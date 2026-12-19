package dev.inkboard.app.gallery;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.warnings.Warning;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Normal build: every picture of the warnings gallery ({@link WarningsGalleryRender}) renders through the
 * production renderer as a Kindle PNG (size after rotation, at most 16 gray values) and deterministically. Writes
 * nothing.
 */
class WarningsGalleryTest {

    @Test
    void everyPictureIsAKindlePng() throws Exception {
        List<Warning> warnings = WarningsGalleryRender.demoWarnings();
        assertThat(warnings).hasSize(7);
        for (WarningsGalleryRender.Shot shot : WarningsGalleryRender.shots()) {
            byte[] png = WarningsGalleryRender.render(shot, warnings);
            var image = ImageIO.read(new java.io.ByteArrayInputStream(png));
            assertThat(image.getWidth()).as(shot.name()).isEqualTo(1072);
            assertThat(image.getHeight()).as(shot.name()).isEqualTo(1448);
            assertThat(FinalGallery.grayCount(png)).as(shot.name()).isBetween(2, 16);
        }
        WarningsGalleryRender.Shot first = WarningsGalleryRender.shots().get(0);
        assertThat(WarningsGalleryRender.render(first, warnings)).isEqualTo(WarningsGalleryRender.render(first,
                warnings));
    }
}
