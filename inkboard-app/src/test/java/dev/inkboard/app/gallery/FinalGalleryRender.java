package dev.inkboard.app.gallery;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.app.gallery.FinalGallery.Rendered;
import dev.inkboard.app.gallery.FinalShots.Shot;
import dev.inkboard.core.render.GrayImages;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Writes the final screenshot gallery to {@code target/gallery/final/} (repository root): the Kindle PNGs in {@code kindle/} and
 * {@code index.html}. Fails (and writes nothing) if any picture fails its checks. Not part of the normal build
 * (the class name does not match the surefire patterns); run it with
 *
 * <pre>scripts/gallery.sh</pre>
 *
 * which is {@code mvn -q -pl inkboard-app -am test -Dtest=FinalGalleryRender -Dsurefire.failIfNoSpecifiedTests=false}.
 * The output is byte-for-byte reproducible.
 */
class FinalGalleryRender {

    /** {@code target/gallery/final} of the repository root, relative to the module directory (surefire's working directory). */
    static final Path OUT = Path.of("..", "target", "gallery", "final");

    @Test
    void renderGallery() throws IOException {
        List<Shot> shots = FinalShots.all();
        List<Rendered> rendered = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Map<String, Integer> grays = new LinkedHashMap<>();
        for (Shot shot : shots) {
            Rendered picture = FinalGallery.render(shot);
            problems.addAll(FinalGallery.check(picture));
            grays.put(shot.file(), FinalGallery.grayCount(picture.png()));
            rendered.add(picture);
        }
        assertThat(problems).isEmpty();

        Path kindle = OUT.resolve("kindle");
        Path upright = kindle.resolve("upright");
        Files.createDirectories(upright);
        // pictures of earlier runs that are no longer in the list
        for (Path dir : List.of(kindle, upright)) {
            try (Stream<Path> old = Files.list(dir)) {
                for (Path file : old.filter(p -> p.getFileName().toString().endsWith(".png")).toList()) {
                    Files.delete(file);
                }
            }
        }
        for (Rendered picture : rendered) {
            Files.write(kindle.resolve(picture.shot().file()), picture.png());
            if (picture.shot().landscape()) {
                // for viewing only: the same page before the final rotation (what the reader of a turned Kindle sees)
                Files.write(upright.resolve(picture.shot().file()), GrayImages.toPng(picture.logical()));
            }
        }
        FinalGallery.writeIndex(OUT, shots, grays);
        System.out.println("Final gallery: " + shots.size() + " Kindle PNGs, all checks passed, "
                + OUT.toAbsolutePath().normalize().resolve("index.html"));
    }
}
