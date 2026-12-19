package dev.inkboard.spi.render;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.LocalizedText;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class RenderContextTest {

    private static final Instant NOW = Instant.parse("2026-12-06T12:52:00Z");
    private static final LocalizedText WEATHER = LocalizedText.of("Wetter", "Weather");

    private final RenderTarget target = new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY,
            ZoneId.of("Europe/Berlin"), null, null);
    private final RenderContext context = RenderContext.builder(target)
            .clock(Clock.fixed(NOW, ZoneOffset.UTC)).batteryLevel(42).charging(true).build();

    @Test
    void timeAndDeviceStateComeFromTheContext() {
        assertThat(context.now().toLocalTime().toString()).isEqualTo("13:52");
        assertThat(context.today().toString()).isEqualTo("2026-12-06");
        assertThat(context.batteryLevel().getAsInt()).isEqualTo(42);
        assertThat(context.charging()).contains(true);
        assertThat(context.lastSeen()).isEmpty();
        assertThat(context.palette().levels()).isEqualTo(16);
        assertThat(context.scale()).isEqualTo(1.0);
        assertThat(context.px(10)).isEqualTo(10);
    }

    @Test
    void dataReportsMergePerSourceAndTheOldestDataWins() {
        context.reportData("weather", WEATHER, NOW.minus(Duration.ofMinutes(10)), Duration.ofHours(1));
        context.reportData("weather", WEATHER, NOW.minus(Duration.ofHours(3)), Duration.ofHours(1));
        context.reportData("weather", WEATHER, NOW.minus(Duration.ofMinutes(5)), Duration.ofHours(1));
        context.reportData("calendar", LocalizedText.same("Kalender"), NOW.minus(Duration.ofMinutes(1)),
                Duration.ofMinutes(30));

        assertThat(context.dataReports()).hasSize(2);
        assertThat(context.staleData()).singleElement().satisfies(report -> {
            assertThat(report.sourceId()).isEqualTo("weather");
            assertThat(report.age(NOW)).isEqualTo(Duration.ofHours(3));
        });
    }

    @Test
    void aWidgetViewKnowsItsInstanceAndReportsIntoTheSameRender() {
        assertThat(context.widgetId()).isEmpty();
        RenderContext widget = context.forWidget("w-1");
        assertThat(widget.widgetId()).contains("w-1");
        assertThat(widget.forWidget("w-1")).isSameAs(widget);
        assertThat(widget.now()).isEqualTo(context.now());
        assertThat(widget.deviceRender()).isEqualTo(context.deviceRender());
        assertThat(widget.persons()).isEqualTo(context.persons());
        widget.reportData("weather", WEATHER, NOW.minus(Duration.ofHours(3)), Duration.ofHours(1));
        assertThat(context.dataReports()).hasSize(1);
        assertThat(context.staleData()).hasSize(1);
        assertThat(context.forWidget("w-2").dataReports()).hasSize(1);
    }

    @Test
    void aReportIsStaleOnlyAfterItsExpectedMaximumAge() {
        DataReport report = new DataReport("x", WEATHER, NOW.minus(Duration.ofHours(1)), Duration.ofHours(1));

        assertThat(report.isStale(NOW)).isFalse();
        assertThat(report.isStale(NOW.plusSeconds(1))).isTrue();
        assertThatThrownBy(() -> new DataReport("x", WEATHER, NOW, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invalidTargetsAndBatteryLevelsAreRejected() {
        assertThatThrownBy(() -> new RenderTarget(1072, 1448, 45, 16, Locale.GERMAN, ZoneOffset.UTC, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RenderContext.builder(target).batteryLevel(101))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
