package dev.inkboard.core.widget;

import static dev.inkboard.core.render.RenderFixtures.SATURDAY;
import static dev.inkboard.core.render.RenderFixtures.context;
import static dev.inkboard.core.render.RenderFixtures.darkPixels;
import static dev.inkboard.core.render.RenderFixtures.widget;
import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.GrayImages;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.render.RenderFixtures;
import dev.inkboard.spi.WidgetType;
import java.awt.image.BufferedImage;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class CoreWidgetsTest {

    private final PageRenderer renderer = RenderFixtures.renderer();

    @Test
    void clockTextsInGermanAndEnglish() {
        var now = SATURDAY.atZone(ZoneId.of("Europe/Berlin"));

        assertThat(ClockWidget.time(now, Locale.GERMANY)).isEqualTo("13:52");
        assertThat(ClockWidget.date(now, Locale.GERMANY, true)).isEqualTo("Samstag, 6. Dezember 2025");
        assertThat(ClockWidget.date(now, Locale.GERMANY, false)).isEqualTo("6. Dezember 2025");
        assertThat(ClockWidget.date(now, Locale.UK, true)).isEqualTo("Saturday, 6 December 2025");
        assertThat(ClockWidget.time(now, Locale.US)).isEqualTo("1:52 PM");
    }

    @Test
    void namesAndConfigLabelsExistInBothLanguages() throws Exception {
        for (WidgetType type : List.<WidgetType>of(new ClockWidget(), new TextWidget(), new BatteryWidget())) {
            String german = type.name().get(Locale.GERMAN);
            String english = type.name().get(Locale.ENGLISH);
            assertThat(german).doesNotStartWith("??").isNotEqualTo(english);
            assertThat(english).doesNotStartWith("??");
            assertThat(type.configSchema().toJson().toString()).doesNotContain("??");
            assertThat(type.defaultSize().w()).isGreaterThanOrEqualTo(type.minSize().w());
        }
        Properties de = new Properties();
        Properties en = new Properties();
        try (var in = new java.io.InputStreamReader(getClass().getResourceAsStream("/dev/inkboard/core/messages_de.properties"),
                java.nio.charset.StandardCharsets.UTF_8)) {
            de.load(in);
        }
        try (var in = new java.io.InputStreamReader(getClass().getResourceAsStream("/dev/inkboard/core/messages_en.properties"),
                java.nio.charset.StandardCharsets.UTF_8)) {
            en.load(in);
        }
        assertThat(de.stringPropertyNames()).isEqualTo(en.stringPropertyNames());
        assertThat(de.getProperty("footer.charging")).isEqualTo("(lädt)");
    }

    @Test
    void eachCoreWidgetDrawsSomethingInEverySizeAndLanguage() {
        for (String locale : List.of("de-DE", "en-GB")) {
            for (String type : List.of(ClockWidget.ID, TextWidget.ID, BatteryWidget.ID)) {
                for (int[] size : new int[][] {{3, 2}, {6, 3}, {12, 6}}) {
                    BufferedImage image = renderer.renderWidget(
                            widget(type, 0, 0, size[0], size[1], "{\"text\":\"Grüße aus Köln – Äpfel & Öl\"}"),
                            context(locale, 0, SATURDAY, 64, false), FooterSettings.DEFAULT);
                    assertThat(darkPixels(image, 0, 0, image.getWidth(), image.getHeight()))
                            .as("%s %s %dx%d", type, locale, size[0], size[1]).isGreaterThan(50);
                }
            }
        }
    }

    @Test
    void theBatteryWidgetWithoutDataSaysSoInsteadOfFailing() {
        BufferedImage unknown = renderer.renderWidget(widget(BatteryWidget.ID, 0, 0, 4, 2, "{}"),
                context("de-DE"), FooterSettings.DEFAULT);
        BufferedImage low = renderer.renderWidget(widget(BatteryWidget.ID, 0, 0, 4, 2, "{}"),
                context("de-DE", 0, SATURDAY, 9, false), FooterSettings.DEFAULT);

        assertThat(GrayImages.toPng(unknown)).isNotEqualTo(GrayImages.toPng(low));
        assertThat(darkPixels(unknown, 0, 0, unknown.getWidth(), unknown.getHeight())).isGreaterThan(50);
    }

    @Test
    void aLowBatteryIsEmphasizedWithAnInvertedBadge() {
        // M9 D: at or below the low threshold the percentage is white on black, so most of its area is dark
        BufferedImage low = renderer.renderWidget(widget(BatteryWidget.ID, 0, 0, 6, 2, "{}"),
                context("de-DE", 0, SATURDAY, 7, false), FooterSettings.DEFAULT);
        BufferedImage normal = renderer.renderWidget(widget(BatteryWidget.ID, 0, 0, 6, 2, "{}"),
                context("de-DE", 0, SATURDAY, 70, false), FooterSettings.DEFAULT);
        BufferedImage charging = renderer.renderWidget(widget(BatteryWidget.ID, 0, 0, 6, 2, "{}"),
                context("de-DE", 0, SATURDAY, 7, true), FooterSettings.DEFAULT);
        int x = low.getWidth() * 2 / 5;
        int lowText = darkPixels(low, x, 0, low.getWidth() - x, low.getHeight());
        int normalText = darkPixels(normal, x, 0, normal.getWidth() - x, normal.getHeight());
        assertThat(lowText).isGreaterThan(normalText * 2);
        // charging is a bolt in the symbol, not a longer text that would shrink the number
        assertThat(GrayImages.toPng(charging)).isNotEqualTo(GrayImages.toPng(low));
        assertThat(darkPixels(charging, x, 0, low.getWidth() - x, low.getHeight())).isEqualTo(lowText);
    }

    @Test
    void aLongUmlautTextIsWrappedInsideItsWidget() {
        String text = "Übermorgen früh: Müllabfuhr (Gelber Sack) – bitte vorher die Größe der Säcke prüfen. "
                .repeat(8);
        BufferedImage image = renderer.renderPage(List.of(widget(TextWidget.ID, 0, 0, 6, 4,
                "{\"text\":\"" + text + "\",\"size\":\"large\"}")), context("de-DE"), FooterSettings.OFF);

        // left half has text, right half (outside the widget) stays empty
        assertThat(darkPixels(image, 0, 0, 536, 362)).isGreaterThan(2000);
        assertThat(darkPixels(image, 540, 0, 532, 1448)).isZero();
        assertThat(darkPixels(image, 0, 365, 536, 1000)).isZero();
    }

    /**
     * M8 adversary r1: the text widget draws ♥ ★ ☀ as the messages widget's vector symbols. Missing-glyph boxes look
     * the same for every code point; the symbols differ from each other, and ❤️ is the same heart as ♥.
     */
    @Test
    void theTextWidgetDrawsSymbolsTheFontLacksAsVectorSymbols() {
        java.util.function.Function<String, byte[]> render = text -> GrayImages.toPng(renderer.renderWidget(
                widget(TextWidget.ID, 0, 0, 4, 2, "{\"text\":\"" + text + "\",\"size\":\"xlarge\"}"),
                context("de-DE"), FooterSettings.DEFAULT));
        byte[] heart = render.apply("\u2665");
        assertThat(heart).isNotEqualTo(render.apply("\u2605")).isNotEqualTo(render.apply("\u2600"));
        assertThat(render.apply("\u2764\ufe0f")).isEqualTo(heart);
        BufferedImage image = renderer.renderWidget(widget(TextWidget.ID, 0, 0, 4, 2,
                "{\"text\":\"\u2665 \u2605 \u2600\"}"), context("de-DE"), FooterSettings.DEFAULT);
        assertThat(darkPixels(image, 0, 0, image.getWidth(), image.getHeight())).isGreaterThan(50);
    }
}
