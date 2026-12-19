package dev.inkboard.core.render;

import static dev.inkboard.core.render.RenderFixtures.context;
import static dev.inkboard.core.render.RenderFixtures.darkPixels;
import static dev.inkboard.core.render.RenderFixtures.gray;
import static dev.inkboard.core.render.RenderFixtures.widget;
import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.testsupport.FixtureWidgets;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.spi.render.RenderContext;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** Structural tests of the renderer: size, gray levels, rotation, determinism, failure isolation. */
class PageRendererTest {

    private static final String BLACK = "{\"brightness\":0}";

    private final PageRenderer renderer = RenderFixtures.renderer();

    @Test
    void aPageHasTheDeviceSizeAndAtMostSixteenGrays() {
        BufferedImage image = renderer.renderPage(List.of(
                widget(ClockWidget.ID, 0, 0, 12, 4, "{}"),
                widget(TextWidget.ID, 0, 4, 12, 4, "{\"text\":\"Grüße\"}"),
                widget(FixtureWidgets.Hello.ID, 0, 8, 6, 2, "{\"brightness\":0.37}")),
                context("de-DE"), FooterSettings.DEFAULT);

        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(image.getHeight()).isEqualTo(1448);
        assertThat(image.getType()).isEqualTo(BufferedImage.TYPE_BYTE_GRAY);
        Set<Integer> grays = grays(image);
        assertThat(grays).hasSizeGreaterThan(2).hasSizeLessThanOrEqualTo(16);
        assertThat(grays).allSatisfy(gray -> assertThat(gray % 17).isZero());
    }

    @Test
    void renderingIsDeterministic() {
        List<WidgetData> list = List.of(widget(ClockWidget.ID, 0, 0, 12, 4, "{}"),
                widget(TextWidget.ID, 0, 4, 12, 6, "{\"text\":\"Äpfel, Öl und Übermut\"}"));

        byte[] first = GrayImages.toPng(renderer.renderPage(list, context("de-DE"), FooterSettings.DEFAULT));
        byte[] second = GrayImages.toPng(renderer.renderPage(list, context("de-DE"), FooterSettings.DEFAULT));

        assertThat(second).isEqualTo(first);
    }

    @Test
    void aFailingWidgetBecomesAnErrorBoxAndTheOthersStillRender() {
        BufferedImage image = renderer.renderPage(List.of(
                widget(FixtureWidgets.Failing.ID, 0, 0, 6, 4, "{}"),
                widget(FixtureWidgets.Hello.ID, 6, 0, 6, 4, BLACK)),
                context("de-DE"), FooterSettings.OFF);

        // the failing widget had painted its area black before it threw; the error box replaced that
        int failingDark = darkPixels(image, 20, 20, 490, 320);
        assertThat(failingDark).isGreaterThan(200).isLessThan(490 * 320 / 3);
        assertThat(gray(image, 30, 200)).isEqualTo(255);
        // the neighbour is intact
        assertThat(gray(image, 800, 200)).isZero();
    }

    @Test
    void unknownWidgetTypesAndBrokenConfigsDoNotBreakThePage() {
        BufferedImage image = renderer.renderPage(List.of(
                widget("nope.missing", 0, 0, 6, 4, "{}"),
                widget(FixtureWidgets.Hello.ID, 6, 0, 6, 4, "not json"),
                widget(FixtureWidgets.Hello.ID, 50, 99, 30, 1, BLACK)),
                context("en-GB"), FooterSettings.DEFAULT);

        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(darkPixels(image, 20, 20, 490, 320)).isGreaterThan(200);
        // broken config: the default brightness 0.5 is used
        assertThat(gray(image, 800, 200)).isEqualTo(136);
    }

    @Test
    void widgetsBelowTheGridAreCutOffAtTheFooter() {
        BufferedImage image = renderer.renderPage(List.of(widget(FixtureWidgets.Hello.ID, 0, 14, 12, 10, BLACK)),
                context("de-DE"), FooterSettings.DEFAULT);

        assertThat(gray(image, 536, 1395)).isZero();
        // the footer row stays white apart from its text and separator
        assertThat(gray(image, 5, 1430)).isEqualTo(255);
    }

    @Test
    void landscapeTargetsAreRenderedInLandscapeAndRotatedForTheDevice() {
        RenderContext landscape = context("de-DE", 90, RenderFixtures.SATURDAY, null, null);
        assertThat(landscape.target().width()).isEqualTo(1448);

        BufferedImage image = renderer.renderPage(List.of(widget(FixtureWidgets.Hello.ID, 0, 0, 1, 1, BLACK)),
                landscape, FooterSettings.OFF);

        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(image.getHeight()).isEqualTo(1448);
        // logical top-left corner (the black cell) ends up top-right after the clockwise turn
        assertThat(gray(image, 1072 - 30, 30)).isZero();
        assertThat(gray(image, 30, 30)).isEqualTo(255);
    }

    @Test
    void aSingleWidgetPreviewHasTheSizeOfItsCells() {
        BufferedImage image = renderer.renderWidget(widget(FixtureWidgets.Hello.ID, 3, 3, 6, 2, BLACK),
                context("de-DE"), FooterSettings.DEFAULT);

        assertThat(image.getWidth()).isEqualTo(536);
        assertThat(image.getHeight()).isBetween(170, 180);
        assertThat(gray(image, 268, 88)).isZero();
    }

    @Test
    void theNoticeImageCarriesTitleAndText() {
        BufferedImage image = renderer.renderMessage("Keine Seiten", "Lege im Admin-Bereich eine Seite an.",
                context("de-DE"), FooterSettings.DEFAULT);

        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(darkPixels(image, 0, 0, 1072, 1400)).isGreaterThan(1000);
    }

    static Set<Integer> grays(BufferedImage image) {
        Set<Integer> grays = new TreeSet<>();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                grays.add(gray(image, x, y));
            }
        }
        return grays;
    }
}
