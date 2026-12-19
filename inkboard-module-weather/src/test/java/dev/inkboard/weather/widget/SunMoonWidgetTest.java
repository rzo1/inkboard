package dev.inkboard.weather.widget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.weather.sun.SunMoonDay;
import jakarta.json.JsonObject;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;

/**
 * Structural "golden" tests of {@code weather.sunmoon} at fixed clocks: renders at the typical sizes, in both
 * languages and styles, deterministically, with at most 16 gray levels, draws in the right places for row and
 * stacked layouts; the texts (DE/EN) for Lauffen, a polar location and DST days; notices instead of crashes.
 */
class SunMoonWidgetTest {

    private static final Rectangle SMALL = new Rectangle(0, 0, 268, 176);
    private static final Rectangle MEDIUM = new Rectangle(0, 0, 536, 265);
    private static final Rectangle LARGE = new Rectangle(0, 0, 1072, 530);
    private static final Rectangle TALL = new Rectangle(0, 0, 357, 706);
    private static final Rectangle TINY = new Rectangle(3, 5, 7, 4);

    /** Saturday 19 December 2026, 14:00 in Lauffen. */
    private static final Instant NOW = Instant.parse("2026-12-19T13:00:00Z");
    private static final double LAT = 49.076;
    private static final double LON = 9.146;
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private final SunMoonWidget widget = new SunMoonWidget();

    static Stream<Arguments> cases() {
        List<Arguments> cases = new ArrayList<>();
        for (Rectangle size : List.of(SMALL, MEDIUM, LARGE, TALL)) {
            for (Locale locale : List.of(Locale.GERMANY, Locale.UK)) {
                for (String config : List.of("{}", "{\"style\":\"large\",\"showTwilight\":true,"
                        + "\"showSolarNoon\":true,\"showMoonTimes\":true}")) {
                    cases.add(Arguments.of(size.width + "x" + size.height + " " + locale + " " + config, size, locale,
                            config));
                }
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void rendersDeterministicallyWithAtMost16Grays(String name, Rectangle bounds, Locale locale, String config) {
        BufferedImage a = WidgetHarness.render(widget, bounds, config, context(NOW, locale, LAT, LON, BERLIN));
        BufferedImage b = WidgetHarness.render(widget, bounds, config, context(NOW, locale, LAT, LON, BERLIN));

        assertThat(WidgetHarness.pixels(a)).as("deterministic").isEqualTo(WidgetHarness.pixels(b));
        assertThat(WidgetHarness.grays(a)).hasSizeLessThanOrEqualTo(16).contains(0, 255);
        assertThat(WidgetHarness.ink(a, bounds)).as("draws something").isGreaterThan(0.01).isLessThan(0.6);
    }

    @Test
    void noDataSourceIsReportedForTheFooter() {
        RenderContext ctx = context(NOW, Locale.GERMANY, LAT, LON, BERLIN);
        WidgetHarness.render(widget, MEDIUM, "{}", ctx);
        assertThat(ctx.dataReports()).isEmpty();
    }

    @Test
    void autoLayoutIsARowWhenWideAndStackedWhenTall() {
        RenderContext ctx = context(NOW, Locale.GERMANY, LAT, LON, BERLIN);
        // wide: the moon icon (a filled dark/white disc) sits in the right half, nothing of it in the lower third
        BufferedImage wide = WidgetHarness.render(widget, MEDIUM, "{}", ctx);
        BufferedImage row = WidgetHarness.render(widget, MEDIUM, "{\"layout\":\"row\"}", ctx);
        assertThat(WidgetHarness.pixels(wide)).isEqualTo(WidgetHarness.pixels(row));
        assertThat(WidgetHarness.ink(wide, new Rectangle(268, 0, 268, 265))).isGreaterThan(0.05);

        BufferedImage tall = WidgetHarness.render(widget, TALL, "{}", ctx);
        BufferedImage stacked = WidgetHarness.render(widget, TALL, "{\"layout\":\"stacked\"}", ctx);
        assertThat(WidgetHarness.pixels(tall)).isEqualTo(WidgetHarness.pixels(stacked));
        assertThat(WidgetHarness.ink(tall, new Rectangle(0, 0, 357, 353))).isGreaterThan(0.02);
        assertThat(WidgetHarness.ink(tall, new Rectangle(0, 353, 357, 353))).isGreaterThan(0.05);
        // forcing the other arrangement changes the picture
        assertThat(WidgetHarness.pixels(WidgetHarness.render(widget, TALL, "{\"layout\":\"row\"}", ctx)))
                .isNotEqualTo(WidgetHarness.pixels(tall));
    }

    @Test
    void sunOnlyAndMoonOnlyAndNothing() {
        RenderContext ctx = context(NOW, Locale.GERMANY, LAT, LON, BERLIN);
        BufferedImage both = WidgetHarness.render(widget, MEDIUM, "{}", ctx);
        BufferedImage sun = WidgetHarness.render(widget, MEDIUM, "{\"showMoon\":false}", ctx);
        BufferedImage moon = WidgetHarness.render(widget, MEDIUM, "{\"showSun\":false}", ctx);
        assertThat(WidgetHarness.pixels(sun)).isNotEqualTo(WidgetHarness.pixels(both));
        assertThat(WidgetHarness.pixels(moon)).isNotEqualTo(WidgetHarness.pixels(both));
        assertThat(WidgetHarness.ink(sun, MEDIUM)).isGreaterThan(0.01);
        assertThat(WidgetHarness.ink(moon, MEDIUM)).isGreaterThan(0.05);
        BufferedImage nothing = WidgetHarness.render(widget, MEDIUM, "{\"showSun\":false,\"showMoon\":false}", ctx);
        assertThat(WidgetHarness.ink(nothing, MEDIUM)).as("a notice").isGreaterThan(0.01);
    }

    @Test
    void withoutLocationAFriendlyNoticeAndNoException() {
        RenderContext ctx = context(NOW, Locale.GERMANY, null, null, BERLIN);
        assertThatCode(() -> WidgetHarness.render(widget, MEDIUM, "{}", ctx)).doesNotThrowAnyException();
        assertThat(WidgetHarness.ink(WidgetHarness.render(widget, MEDIUM, "{}", ctx), MEDIUM)).isGreaterThan(0.01);
    }

    @Test
    void tinyAndPolarAndSouthernRenderWithoutException() {
        assertThatCode(() -> WidgetHarness.render(widget, TINY, "{}", context(NOW, Locale.GERMANY, LAT, LON, BERLIN)))
                .doesNotThrowAnyException();
        for (String at : List.of("2026-12-21T11:00:00Z", "2027-06-21T11:00:00Z", "2026-12-23T11:00:00Z")) {
            for (double lat : new double[] {69.65, 78.22, -77.85, 89.9, -89.9}) {
                RenderContext ctx = context(Instant.parse(at), Locale.GERMANY, lat, 18.96, ZoneId.of("Europe/Oslo"));
                assertThatCode(() -> WidgetHarness.render(widget, LARGE, "{\"style\":\"large\",\"showTwilight\":true,"
                        + "\"showSolarNoon\":true,\"showMoonTimes\":true}", ctx)).as("%s %s", at, lat)
                        .doesNotThrowAnyException();
            }
        }
    }

    @Test
    void germanTextsForLauffen() {
        RenderContext ctx = context(NOW, Locale.GERMANY, LAT, LON, BERLIN);
        SunMoonDay day = SunMoonDay.compute(NOW, BERLIN, LAT, LON);
        JsonObject all = WidgetHarness.config(widget, "{\"showTwilight\":true,\"showSolarNoon\":true,"
                + "\"showMoonTimes\":true}");
        assertThat(plain(SunMoonWidget.sunLines(all, ctx, day, false))).containsExactly(
                "[SUNRISE] 08:14 [SUNSET] 16:27",
                "Tageslänge 8 h 13 min (-17 s)",
                "Dämmerung 07:36 – 17:05",
                "Mittag 12:20");
        assertThat(plain(SunMoonWidget.moonLines(all, ctx, day, false))).containsExactly(
                "Zunehmender Mond",
                "73 % beleuchtet",
                "Vollmond Do 24.12.",
                "Neumond Do 07.01.",
                "[MOONSET] 02:30 [MOONRISE] 12:51");
        assertThat(plain(SunMoonWidget.sunLines(all, ctx, day, true))).containsExactly(
                "Sonne",
                "[SUNRISE] 08:14 [SUNSET] 16:27",
                "Tageslänge 8 h 13 min",
                "-17 s zu gestern",
                "Dämmerung 07:36 – 17:05",
                "Mittag 12:20");
        assertThat(plain(SunMoonWidget.moonLines(all, ctx, day, true))).contains("Mond", "Vollmond Do 24.12. 02:28",
                "Neumond Do 07.01. 21:24");
    }

    @Test
    void englishTexts() {
        RenderContext ctx = context(NOW, Locale.UK, LAT, LON, BERLIN);
        SunMoonDay day = SunMoonDay.compute(NOW, BERLIN, LAT, LON);
        JsonObject defaults = WidgetHarness.config(widget, "{}");
        assertThat(plain(SunMoonWidget.sunLines(defaults, ctx, day, false))).containsExactly(
                "[SUNRISE] 08:14 [SUNSET] 16:27",
                "Day length 8 h 13 min (-17 s)");
        assertThat(plain(SunMoonWidget.moonLines(defaults, ctx, day, false))).containsExactly(
                "Waxing gibbous",
                "73 % illuminated",
                "Full moon Thu 24 Dec",
                "New moon Thu 7 Jan");
        JsonObject noChange = WidgetHarness.config(widget, "{\"showDayLengthChange\":false}");
        assertThat(plain(SunMoonWidget.sunLines(noChange, ctx, day, false))).contains("Day length 8 h 13 min");
    }

    @Test
    void polarNightAndPolarDayTexts() {
        ZoneId oslo = ZoneId.of("Europe/Oslo");
        Instant winter = Instant.parse("2026-12-21T11:00:00Z");
        RenderContext ctx = context(winter, Locale.GERMANY, 69.65, 18.96, oslo);
        JsonObject config = WidgetHarness.config(widget, "{\"showTwilight\":true}");
        assertThat(plain(SunMoonWidget.sunLines(config, ctx, SunMoonDay.compute(winter, oslo, 69.65, 18.96), false)))
                .containsExactly("Sonne geht nicht auf", "Tageslänge 0 min (±0 min)", "Dämmerung 09:31 – 13:53");

        Instant summer = Instant.parse("2027-06-21T11:00:00Z");
        RenderContext en = context(summer, Locale.UK, 69.65, 18.96, oslo);
        assertThat(plain(SunMoonWidget.sunLines(config, en, SunMoonDay.compute(summer, oslo, 69.65, 18.96), false)))
                .containsExactly("The sun does not set", "Day length 24 h (±0 min)");
    }

    @Test
    void transitionDaysOfTheMidnightSunExplainTheMissingTimeAndKeepTheDayLength() {
        ZoneId oslo = ZoneId.of("Europe/Oslo");
        JsonObject config = WidgetHarness.config(widget, "{}");
        // Tromsø: the last day of the midnight sun, no sunrise, the sunset after local midnight
        Instant end = Instant.parse("2027-07-26T11:00:00Z");
        List<String> tromso = plain(SunMoonWidget.sunLines(config, context(end, Locale.GERMANY, 69.65, 18.96, oslo),
                SunMoonDay.compute(end, oslo, 69.65, 18.96), false));
        assertThat(tromso.get(0)).startsWith("[SUNRISE] – [SUNSET] 00:").endsWith("(+1)");
        assertThat(tromso.get(1)).isEqualTo("Ende der Mitternachtssonne");
        assertThat(tromso.get(2)).startsWith("Tageslänge 2");
        // 72° N: the first day of the midnight sun, sunrise after midnight, no sunset
        Instant start = Instant.parse("2026-05-08T11:00:00Z");
        List<String> north = plain(SunMoonWidget.sunLines(config, context(start, Locale.UK, 72.0, 18.96, oslo),
                SunMoonDay.compute(start, oslo, 72.0, 18.96), false));
        assertThat(north.get(0)).startsWith("[SUNRISE] 01:").endsWith("[SUNSET] –");
        assertThat(north.get(1)).isEqualTo("The sun does not set tonight");
        assertThat(north.get(2)).startsWith("Day length 2");
    }

    @Test
    void theMoonStaysUpInTromsoAndADayWithoutMoonriseInLauffen() {
        ZoneId oslo = ZoneId.of("Europe/Oslo");
        Instant at = Instant.parse("2026-12-23T11:00:00Z");
        JsonObject config = WidgetHarness.config(widget, "{\"showMoonTimes\":true}");
        RenderContext tromso = context(at, Locale.GERMANY, 69.65, 18.96, oslo);
        assertThat(plain(SunMoonWidget.moonLines(config, tromso, SunMoonDay.compute(at, oslo, 69.65, 18.96), false)))
                .last().isEqualTo("Mond geht nicht unter");

        Instant noRise = Instant.parse("2026-12-30T12:00:00Z");
        RenderContext lauffen = context(noRise, Locale.GERMANY, LAT, LON, BERLIN);
        assertThat(plain(SunMoonWidget.moonLines(config, lauffen, SunMoonDay.compute(noRise, BERLIN, LAT, LON), false)))
                .startsWith("Letztes Viertel").last().isEqualTo("[MOONSET] 11:35 [MOONRISE] kein Aufgang");
    }

    @Test
    void dstSwitchDays() {
        JsonObject config = WidgetHarness.config(widget, "{}");
        Instant spring = Instant.parse("2026-03-29T10:00:00Z");
        RenderContext ctx = context(spring, Locale.GERMANY, LAT, LON, BERLIN);
        assertThat(plain(SunMoonWidget.sunLines(config, ctx, SunMoonDay.compute(spring, BERLIN, LAT, LON), false)))
                .containsExactly("[SUNRISE] 07:07 [SUNSET] 19:50", "Tageslänge 12 h 42 min (+4 min)");
        Instant autumn = Instant.parse("2026-10-25T10:00:00Z");
        RenderContext fall = context(autumn, Locale.UK, LAT, LON, BERLIN);
        assertThat(plain(SunMoonWidget.sunLines(config, fall, SunMoonDay.compute(autumn, BERLIN, LAT, LON), false)))
                .containsExactly("[SUNRISE] 06:59 [SUNSET] 17:15", "Day length 10 h 15 min (-3 min)");
    }

    @Test
    void configSchemaDefaultsAndValidation() {
        JsonObject defaults = widget.configSchema().defaults();
        assertThat(defaults.getBoolean("showSun")).isTrue();
        assertThat(defaults.getBoolean("showMoon")).isTrue();
        assertThat(defaults.getBoolean("showDayLengthChange")).isTrue();
        assertThat(defaults.getBoolean("showTwilight")).isFalse();
        assertThat(defaults.getString("layout")).isEqualTo("auto");
        assertThat(defaults.getString("style")).isEqualTo("compact");
        assertThat(widget.configSchema().validate(WidgetHarness.config(widget, "{\"layout\":\"stacked\"}"))).isEmpty();
        try (var reader = jakarta.json.Json.createReader(new java.io.StringReader("{\"layout\":\"diagonal\"}"))) {
            assertThat(widget.configSchema().validate(reader.readObject())).hasSize(1);
        }
        assertThat(widget.id()).isEqualTo("weather.sunmoon");
        assertThat(widget.name().get(Locale.GERMAN)).isEqualTo("Sonne & Mond");
        assertThat(widget.name().get(Locale.ENGLISH)).isEqualTo("Sun & moon");
    }

    private static List<String> plain(List<SunMoonWidget.Line> lines) {
        return lines.stream().map(SunMoonWidget.Line::plain).toList();
    }

    private static RenderContext context(Instant now, Locale locale, Double lat, Double lon, ZoneId zone) {
        RenderTarget target = new RenderTarget(1072, 1448, 0, 16, locale, zone, lat, lon);
        return RenderContext.builder(target).clock(Clock.fixed(now, ZoneOffset.UTC)).build();
    }
}
