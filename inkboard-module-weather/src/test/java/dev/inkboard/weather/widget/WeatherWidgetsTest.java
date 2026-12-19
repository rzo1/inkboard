package dev.inkboard.weather.widget;

import static dev.inkboard.weather.widget.WidgetHarness.LAT;
import static dev.inkboard.weather.widget.WidgetHarness.LON;
import static dev.inkboard.weather.widget.WidgetHarness.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.DataReport;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.weather.dwd.DwdAttribution;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.ForecastStep;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.icon.WeatherIcon;
import dev.inkboard.weather.view.DaySummary;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Structural "golden" tests of the three weather widgets on the real DWD fixture (Q246 Neckarwestheim, issued
 * 2026-12-06 09 UTC) at a fixed clock: they render at all typical sizes and in both languages without
 * exceptions, deterministically, with at most 16 gray levels; they report the data age for the footer; they
 * draw a friendly notice instead of crashing when there is no station or no data.
 */
class WeatherWidgetsTest {

    /** Grid cells of a portrait Paperwhite (12 columns of about 89 px, 16 rows of about 88 px). */
    private static final Rectangle SMALL = new Rectangle(0, 0, 268, 176);
    private static final Rectangle MEDIUM = new Rectangle(0, 0, 536, 265);
    private static final Rectangle LARGE = new Rectangle(0, 0, 1072, 530);
    private static final Rectangle TALL = new Rectangle(0, 0, 357, 706);
    private static final Rectangle TINY = new Rectangle(3, 5, 7, 4);

    static List<Function<WeatherLookup, WidgetType>> widgets() {
        return List.of(CurrentWeatherWidget::new, HourlyWeatherWidget::new, ForecastWeatherWidget::new);
    }

    static Stream<Arguments> cases() {
        List<Arguments> cases = new ArrayList<>();
        for (Function<WeatherLookup, WidgetType> widget : widgets()) {
            for (Rectangle size : List.of(SMALL, MEDIUM, LARGE, TALL)) {
                for (Locale locale : List.of(Locale.GERMANY, Locale.UK)) {
                    WidgetType type = widget.apply(WidgetHarness.fresh());
                    cases.add(Arguments.of(type.id() + " " + size.width + "x" + size.height + " " + locale, type,
                            size, locale));
                }
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void rendersDeterministicallyWithAtMost16Grays(String name, WidgetType widget, Rectangle bounds, Locale locale) {
        RenderContext first = WidgetHarness.context(NOW, locale, LAT, LON);
        BufferedImage a = WidgetHarness.render(widget, bounds, "{}", first);
        BufferedImage b = WidgetHarness.render(widget, bounds, "{}", WidgetHarness.context(NOW, locale, LAT, LON));

        assertThat(WidgetHarness.pixels(a)).as("deterministic").isEqualTo(WidgetHarness.pixels(b));
        assertThat(WidgetHarness.grays(a)).hasSizeLessThanOrEqualTo(16).contains(0, 255);
        assertThat(WidgetHarness.ink(a, bounds)).as("draws something").isGreaterThan(0.01).isLessThan(0.6);
        assertThat(first.dataReports()).extracting(DataReport::sourceId).containsExactly("weather.mosmix");
    }

    @Test
    void theConfigurationChangesThePicture() {
        RenderContext ctx = WidgetHarness.context(NOW);
        WidgetType hourly = new HourlyWeatherWidget(WidgetHarness.fresh());
        assertThat(WidgetHarness.pixels(WidgetHarness.render(hourly, LARGE, "{\"stepHours\":\"3\"}", ctx)))
                .isNotEqualTo(WidgetHarness.pixels(WidgetHarness.render(hourly, LARGE, "{}", ctx)));
        WidgetType forecast = new ForecastWeatherWidget(WidgetHarness.fresh());
        assertThat(WidgetHarness.pixels(WidgetHarness.render(forecast, LARGE, "{\"layout\":\"rows\"}", ctx)))
                .isNotEqualTo(WidgetHarness.pixels(WidgetHarness.render(forecast, LARGE, "{}", ctx)));
        WidgetType current = new CurrentWeatherWidget(WidgetHarness.fresh());
        assertThat(WidgetHarness.pixels(WidgetHarness.render(current, MEDIUM,
                "{\"showDetails\":false,\"showTodayRange\":false,\"showStation\":true}", ctx)))
                .isNotEqualTo(WidgetHarness.pixels(WidgetHarness.render(current, MEDIUM, "{}", ctx)));
    }

    @Test
    void tinyAndOddBoundsNeverThrow() {
        for (Function<WeatherLookup, WidgetType> factory : widgets()) {
            for (WeatherLookup lookup : List.of(WidgetHarness.fresh(), WidgetHarness.missing("HTTP 500"),
                    WidgetHarness.problem(WeatherData.Problem.NO_LOCATION))) {
                WidgetType widget = factory.apply(lookup);
                for (Rectangle bounds : List.of(TINY, new Rectangle(0, 0, 1, 1), new Rectangle(0, 0, 1072, 20),
                        new Rectangle(0, 0, 20, 1400))) {
                    assertThatCode(() -> WidgetHarness.render(widget, bounds, "{}", WidgetHarness.context(NOW)))
                            .as(widget.id() + " " + bounds).doesNotThrowAnyException();
                }
            }
        }
    }

    @Test
    void theAgeOfTheShownDataGoesToTheFooter() {
        Forecast forecast = WidgetHarness.forecast();
        // fetched 10:20 UTC, stale after 3 h
        RenderContext fresh = WidgetHarness.context(NOW);
        WidgetHarness.render(new CurrentWeatherWidget(WidgetHarness.fresh()), MEDIUM, "{}", fresh);
        DataReport report = fresh.dataReports().getFirst();
        assertThat(report.dataTime()).isEqualTo(forecast.fetchedAt());
        assertThat(report.expectedMaxAge()).isEqualTo(RefreshPolicy.defaults().staleAfter());
        assertThat(report.label().get(Locale.GERMAN)).isEqualTo("Wetter");
        assertThat(fresh.staleData()).isEmpty();

        // offline for a while: the cache still has the old forecast, the widget shows it, the footer marks it
        RenderContext later = WidgetHarness.context(forecast.fetchedAt().plus(Duration.ofHours(3)).plusSeconds(60));
        WeatherLookup offline = WidgetHarness.data(forecast, ForecastSnapshot.Status.STALE, "connect timed out");
        BufferedImage image = WidgetHarness.render(new HourlyWeatherWidget(offline), LARGE, "{}", later);
        assertThat(later.staleData()).extracting(DataReport::sourceId).containsExactly("weather.mosmix");
        assertThat(later.staleData().getFirst().age(later.clock().instant())).isGreaterThan(Duration.ofHours(3));
        assertThat(WidgetHarness.ink(image, LARGE)).isGreaterThan(0.01);
    }

    @Test
    void oldDataGetsTheWidgetsOwnStaleMarkerBesideTheAttribution() {
        // M9 D: like the departures board, the widget itself marks old data ("⚠ Stand 10:20" at the left of the
        // attribution line); fresh data leaves that part of the line empty
        Forecast forecast = WidgetHarness.forecast();
        for (Function<WeatherLookup, WidgetType> factory : widgets()) {
            RenderContext fresh = WidgetHarness.context(NOW);
            BufferedImage freshImage = WidgetHarness.render(factory.apply(WidgetHarness.fresh()), MEDIUM, "{}", fresh);
            RenderContext later = WidgetHarness.context(forecast.fetchedAt().plus(Duration.ofHours(3)).plusSeconds(60));
            BufferedImage oldImage = WidgetHarness.render(factory.apply(WidgetHarness.data(forecast,
                    ForecastSnapshot.Status.STALE, "connect timed out")), MEDIUM, "{}", later);
            // the left third of the attribution line (bottom 26 px)
            Rectangle marker = new Rectangle(0, MEDIUM.height - 26, MEDIUM.width / 3, 26);
            String id = factory.apply(null).id();
            assertThat(WidgetHarness.ink(freshImage, marker)).as(id + " fresh").isZero();
            assertThat(WidgetHarness.ink(oldImage, marker)).as(id + " old").isGreaterThan(0.02);
        }
    }

    @Test
    void aRunThatIsNoLongerUpdatedCountsAsOldAlthoughItWasJustConfirmed() {
        Forecast forecast = WidgetHarness.forecast();
        Instant now = forecast.issueTime().plus(RefreshPolicy.MAX_RUN_AGE).plusSeconds(3600);
        Forecast confirmed = forecast.withFetchedAt(now.minusSeconds(60));
        RenderContext ctx = WidgetHarness.context(now);

        WidgetHarness.render(new ForecastWeatherWidget(WidgetHarness.data(confirmed, ForecastSnapshot.Status.STALE,
                null)), LARGE, "{}", ctx);

        assertThat(ctx.staleData()).hasSize(1);
        assertThat(ctx.staleData().getFirst().dataTime()).isEqualTo(forecast.issueTime());
    }

    @Test
    void aForecastThatEndedShowsANoticeAndIsMarkedStale() {
        Forecast forecast = WidgetHarness.forecast();
        Instant now = forecast.validUntil().plus(Duration.ofHours(5));
        for (Function<WeatherLookup, WidgetType> factory : widgets()) {
            RenderContext ctx = WidgetHarness.context(now);
            WidgetType widget = factory.apply(WidgetHarness.data(forecast, ForecastSnapshot.Status.STALE, null));
            BufferedImage image = WidgetHarness.render(widget, MEDIUM, "{}", ctx);
            assertThat(WidgetHarness.ink(image, MEDIUM)).as(widget.id()).isGreaterThan(0.005);
            assertThat(ctx.staleData()).as(widget.id()).hasSize(1);
        }
    }

    @Test
    void withoutStationOrDataAFriendlyNoticeIsDrawnAndNothingIsReported() {
        List<WeatherLookup> lookups = List.of(WidgetHarness.problem(WeatherData.Problem.NO_LOCATION),
                WidgetHarness.problem(WeatherData.Problem.CATALOG_MISSING), WidgetHarness.missing(null),
                WidgetHarness.missing("HTTP 503"));
        List<byte[]> pictures = new ArrayList<>();
        for (WeatherLookup lookup : lookups) {
            RenderContext ctx = WidgetHarness.context(NOW);
            BufferedImage image = WidgetHarness.render(new CurrentWeatherWidget(lookup), MEDIUM, "{}", ctx);
            assertThat(WidgetHarness.ink(image, MEDIUM)).isGreaterThan(0.01);
            assertThat(WidgetHarness.grays(image)).hasSizeLessThanOrEqualTo(16);
            assertThat(ctx.dataReports()).isEmpty();
            pictures.add(WidgetHarness.pixels(image));
        }
        // four different texts
        for (int i = 0; i < pictures.size(); i++) {
            for (int j = i + 1; j < pictures.size(); j++) {
                assertThat(Arrays.equals(pictures.get(i), pictures.get(j))).as(i + " vs " + j).isFalse();
            }
        }
    }

    @Test
    void theDwdAttributionIsDrawnUnderTheData() {
        for (Locale locale : List.of(Locale.GERMANY, Locale.UK)) {
            for (Function<WeatherLookup, WidgetType> factory : widgets()) {
                RenderContext ctx = WidgetHarness.context(NOW, locale, LAT, LON);
                BufferedImage widget = WidgetHarness.render(factory.apply(WidgetHarness.fresh()), MEDIUM, "{}", ctx);

                // the attribution alone, drawn by the same code into the same inner area
                BufferedImage alone = new BufferedImage(MEDIUM.width, MEDIUM.height, BufferedImage.TYPE_BYTE_GRAY);
                Graphics2D g = alone.createGraphics();
                g.setColor(ctx.palette().white());
                g.fillRect(0, 0, MEDIUM.width, MEDIUM.height);
                dev.inkboard.spi.render.TextPainter.applyHints(g);
                int pad = ctx.px(6);
                Rectangle inner = new Rectangle(pad, pad, MEDIUM.width - 2 * pad, MEDIUM.height - 2 * pad);
                Rectangle above = WeatherWidgetBase.attribution(g, inner, ctx);
                g.dispose();
                WidgetHarness.quantize(alone, ctx);

                Rectangle strip = new Rectangle(0, above.y + above.height, MEDIUM.width,
                        MEDIUM.height - above.y - above.height);
                assertThat(WidgetHarness.ink(alone, strip)).isGreaterThan(0.02);
                for (int y = strip.y; y < strip.y + strip.height; y++) {
                    for (int x = 0; x < MEDIUM.width; x++) {
                        assertThat(widget.getRaster().getSample(x, y, 0))
                                .as("%s %s pixel %d,%d", factory.apply(null).id(), locale, x, y)
                                .isEqualTo(alone.getRaster().getSample(x, y, 0));
                    }
                }
            }
        }
        assertThat(DwdAttribution.text(Locale.GERMANY)).isEqualTo("Quelle: Deutscher Wetterdienst");
        assertThat(DwdAttribution.text(Locale.UK)).isEqualTo("Source: Deutscher Wetterdienst");
    }

    @Test
    void dayAndNightComeFromTheSunAtTheTargetsLocation() {
        ForecastStep clear = ForecastStep.builder(NOW).weatherCode(0).cloudCoverPct(0.0).build();
        RenderContext lauffen = WidgetHarness.context(NOW);
        // 13:05 UTC in December: day in Lauffen
        assertThat(WeatherWidgetBase.icon(clear, NOW, lauffen, WidgetHarness.station())).isEqualTo(WeatherIcon.CLEAR_DAY);
        // 17:00 UTC: after sunset (16:30 local time is about 15:30 UTC)
        Instant evening = Instant.parse("2026-12-06T17:00:00Z");
        assertThat(WeatherWidgetBase.icon(clear, evening, lauffen, WidgetHarness.station()))
                .isEqualTo(WeatherIcon.CLEAR_NIGHT);
        // a target on the other side of the earth: same instant, other answer (location of the target counts)
        RenderContext auckland = WidgetHarness.context(NOW, Locale.UK, -36.85, 174.76);
        assertThat(WeatherWidgetBase.icon(clear, NOW, auckland, WidgetHarness.station()))
                .isEqualTo(WeatherIcon.CLEAR_NIGHT);
        // without a location of the target: the station's
        RenderContext unlocated = WidgetHarness.context(NOW, Locale.GERMANY, null, null);
        assertThat(WeatherWidgetBase.icon(clear, NOW, unlocated, WidgetHarness.station())).isEqualTo(WeatherIcon.CLEAR_DAY);
    }

    @Test
    void theForecastShowsTodayAndThenOnlyCompleteDays() {
        Forecast forecast = WidgetHarness.forecast();
        RenderContext ctx = WidgetHarness.context(NOW);
        List<DaySummary> days = ForecastWeatherWidget.days(forecast, ctx, 10, true);

        assertThat(days.getFirst().date()).isEqualTo(LocalDate.of(2026, 12, 6));
        assertThat(days.subList(1, days.size())).allMatch(DaySummary::complete);
        assertThat(days).hasSizeBetween(9, 10);
        assertThat(ForecastWeatherWidget.days(forecast, ctx, 3, false)).extracting(DaySummary::date)
                .containsExactly(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9));
    }

    @Test
    void schemasAndSizes() {
        for (Function<WeatherLookup, WidgetType> factory : widgets()) {
            WidgetType widget = factory.apply(null);
            assertThat(widget.id()).startsWith("weather.");
            assertThat(widget.minSize().w()).isLessThanOrEqualTo(widget.defaultSize().w());
            assertThat(widget.minSize().h()).isLessThanOrEqualTo(widget.defaultSize().h());
            assertThat(widget.configSchema().validate(widget.configSchema().defaults())).isEmpty();
            assertThat(widget.name().get(Locale.GERMAN)).doesNotContain("??");
            assertThat(widget.name().get(Locale.ENGLISH)).doesNotContain("??");
            widget.configSchema().fields().forEach(field -> {
                assertThat(field.label().get(Locale.GERMAN)).doesNotContain("??");
                assertThat(field.label().get(Locale.ENGLISH)).doesNotContain("??");
            });
        }
        assertThat(new HourlyWeatherWidget().configSchema().validate(
                jakarta.json.Json.createObjectBuilder().add("hours", 30).build())).isNotEmpty();
    }
}
