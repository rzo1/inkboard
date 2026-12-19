package dev.inkboard.core.render;

import static dev.inkboard.core.render.RenderFixtures.SATURDAY;
import static dev.inkboard.core.render.RenderFixtures.context;
import static dev.inkboard.core.render.RenderFixtures.darkPixels;
import static dev.inkboard.core.render.RenderFixtures.gray;
import static dev.inkboard.core.render.RenderFixtures.widget;
import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.render.FooterSettings.Corner;
import dev.inkboard.core.testsupport.FixtureWidgets;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.render.RenderContext;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** The "last updated" footer: drawn by the pipeline, in logical orientation, before quantizing and rotating. */
class FooterTest {

    private static final String WHITE = "{\"brightness\":1}";
    private static final FooterSettings WITH_BATTERY = new FooterSettings(true, Corner.BOTTOM_RIGHT, true);

    private final PageRenderer renderer = RenderFixtures.renderer();

    @Test
    void germanAndEnglishTexts() {
        assertThat(FooterPainter.text(context("de-DE"), FooterSettings.DEFAULT)).isEqualTo("Stand: Sa 06.12. 13:52");
        assertThat(FooterPainter.text(context("en-GB"), FooterSettings.DEFAULT))
                .isEqualTo("Updated: Sat 06 Dec 13:52");
        assertThat(FooterPainter.text(context("en-US"), FooterSettings.DEFAULT))
                .isEqualTo("Updated: Sat 06 Dec 13:52");
    }

    @Test
    void theBatteryIsShownOnlyWhenEnabledAndKnown() {
        RenderContext charging = context("de-DE", 0, SATURDAY, 57, true);

        assertThat(FooterPainter.text(charging, WITH_BATTERY)).isEqualTo("Stand: Sa 06.12. 13:52 · Akku 57 % (lädt)");
        assertThat(FooterPainter.text(context("en-GB", 0, SATURDAY, 8, false), WITH_BATTERY))
                .isEqualTo("Updated: Sat 06 Dec 13:52 · Battery 8 %");
        assertThat(FooterPainter.text(charging, FooterSettings.DEFAULT)).isEqualTo("Stand: Sa 06.12. 13:52");
        assertThat(FooterPainter.text(context("de-DE"), WITH_BATTERY)).isEqualTo("Stand: Sa 06.12. 13:52");
    }

    @Test
    void staleDataIsNamedWithItsAge() {
        RenderContext ctx = context("de-DE");
        ctx.reportData("weather", LocalizedText.of("Wetter", "Weather"), SATURDAY.minus(Duration.ofMinutes(190)),
                Duration.ofHours(1));
        ctx.reportData("calendar", LocalizedText.of("Kalender", "Calendar"), SATURDAY.minus(Duration.ofMinutes(5)),
                Duration.ofHours(1));

        assertThat(FooterPainter.staleText(ctx)).isEqualTo("Wetter 3 h alt");
        assertThat(FooterPainter.staleText(context("de-DE"))).isNull();
        assertThat(FooterPainter.age(Duration.ofSeconds(20), Locale.GERMAN)).isEqualTo("1 min");
        assertThat(FooterPainter.age(Duration.ofMinutes(59), Locale.ENGLISH)).isEqualTo("59 min");
        assertThat(FooterPainter.age(Duration.ofDays(3), Locale.GERMAN)).isEqualTo("3 Tg.");
        assertThat(FooterPainter.age(Duration.ofDays(3), Locale.ENGLISH)).isEqualTo("3 d");

        RenderContext english = context("en-GB");
        english.reportData("weather", LocalizedText.of("Wetter", "Weather"), SATURDAY.minus(Duration.ofHours(3)),
                Duration.ofHours(1));
        assertThat(FooterPainter.staleText(english)).isEqualTo("Weather 3 h old");
    }

    @Test
    void theFooterIsLegibleAfterQuantizationInItsCorner() {
        BufferedImage image = renderer.renderPage(List.of(), context("de-DE"), FooterSettings.DEFAULT);

        int right = darkPixels(image, 536, 1408, 536, 40);
        int left = darkPixels(image, 0, 1414, 536, 34);
        assertThat(right).as("text pixels in the bottom right").isGreaterThan(400);
        assertThat(left).as("nothing but the separator on the left").isZero();
        // real black text on white, not just gray smudge
        assertThat(countGray(image, 536, 1408, 536, 40, 0)).isGreaterThan(150);
        assertThat(gray(image, 536, 700)).isEqualTo(255);
    }

    @Test
    void theFooterIsAbsentWhenSwitchedOff() {
        BufferedImage image = renderer.renderPage(List.of(), context("de-DE"), FooterSettings.OFF);

        assertThat(darkPixels(image, 0, 1380, 1072, 68)).isZero();
        assertThat(PageRendererTest.grays(image)).containsExactly(255);
    }

    @Test
    void widgetsNeverPaintIntoTheReservedFooter() {
        BufferedImage image = renderer.renderPage(List.of(widget(FixtureWidgets.Hello.ID, 0, 0, 12, 30, "{\"brightness\":0}")),
                context("de-DE"), new FooterSettings(true, Corner.TOP_LEFT, false));

        // top-left footer: white with text on the left, nothing on the right
        assertThat(darkPixels(image, 0, 4, 536, 34)).isGreaterThan(400);
        assertThat(darkPixels(image, 600, 4, 472, 34)).isZero();
        // widget area below it is black
        assertThat(gray(image, 536, 700)).isZero();
    }

    @Test
    void theStaleMarkerAppearsOnTheOtherSide() {
        RenderContext ctx = context("de-DE");
        ctx.reportData("weather", LocalizedText.of("Wetter", "Weather"), SATURDAY.minus(Duration.ofHours(3)),
                Duration.ofHours(1));

        BufferedImage stale = renderer.renderPage(List.of(widget(FixtureWidgets.Hello.ID, 0, 0, 12, 2, WHITE)), ctx,
                FooterSettings.DEFAULT);

        assertThat(darkPixels(stale, 0, 1414, 536, 34)).as("warning sign and text on the left").isGreaterThan(300);
    }

    @Test
    void theFooterIsDrawnInLogicalOrientationAndRotatedWithThePage() {
        BufferedImage image = renderer.renderPage(List.of(), context("de-DE", 90, SATURDAY, null, null),
                FooterSettings.DEFAULT);

        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(image.getHeight()).isEqualTo(1448);
        // logical bottom band (1448 wide, round(1072 * 0.025) = 27 high) lands on the device's left
        // edge after a clockwise turn; logical bottom right = device bottom left
        assertThat(darkPixels(image, 0, 724, 27, 724)).isGreaterThan(250);
        assertThat(darkPixels(image, 4, 0, 23, 700)).isZero();
        assertThat(darkPixels(image, 1032, 0, 40, 1448)).isZero();
    }

    private static int countGray(BufferedImage image, int x0, int y0, int width, int height, int value) {
        int count = 0;
        for (int y = y0; y < y0 + height; y++) {
            for (int x = x0; x < x0 + width; x++) {
                if (gray(image, x, y) == value) {
                    count++;
                }
            }
        }
        return count;
    }
}
