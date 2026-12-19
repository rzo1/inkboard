package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.render.RenderFixtures;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.widget.ClockWidget;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M1 round 1 (MINOR; fixed, opt-in removed).
 *
 * <p>The Kindle path ({@code KindleService.fetch}) renders with {@code render.context(target)},
 * i.e. with the live application clock. {@code RenderContext.now()} reads that clock again on every
 * call: the clock widget reads it, the footer reads it ({@code FooterPainter.text}), the stale marker
 * reads it ({@code FooterPainter.staleText}). A render that straddles a minute boundary therefore
 * shows e.g. "13:52" in the clock widget and "Stand: ... 13:53" in the footer, and the image is not
 * the one the preview with {@code at=<render instant>} produces (claim A3). The playlist choice in
 * {@code TargetService.recordVisit} uses yet another reading of the clock.
 *
 * <p>Expected: one render is one instant. The image rendered through {@code RenderService} with a
 * clock that moves while the page is drawn equals the image for that clock frozen at its first
 * reading.
 */
class RenderInstantAdversaryTest {

    @Test
    void oneKindleRenderUsesOneInstant() throws Exception {

        Instant start = Instant.parse("2025-12-06T12:52:59Z");
        // every reading of the clock is one minute later than the one before
        AtomicReference<Instant> next = new AtomicReference<>(start);
        Clock ticking = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return next.getAndUpdate(now -> now.plus(Duration.ofMinutes(1)));
            }
        };

        TargetEntity target = new TargetEntity("00000000-0000-4000-8000-000000000001", 0L);
        TargetData data = TargetData.defaults("Küche");
        target.setName(data.name());
        target.setWidth(data.width());
        target.setHeight(data.height());
        target.setRotation(0);
        target.setGrayLevels(data.grayLevels());
        target.setLocale(data.locale());
        target.setTimezone(data.timezone());
        target.setRefreshSeconds(data.refreshSeconds());
        target.setFooterEnabled(true);
        target.setFooterCorner("bottom-right");
        target.setFooterBattery(false);
        List<WidgetData> widgets = List.of(RenderFixtures.widget(ClockWidget.ID, 0, 0, 12, 4, "{}"));

        byte[] kindle = service(ticking).pagePng(widgets, service(ticking).context(target),
                TargetData.of(target).footer());
        byte[] frozen = service(ticking).pagePng(widgets,
                service(ticking).context(target, Clock.fixed(start, ZoneOffset.UTC)), TargetData.of(target).footer());

        assertThat(java.util.Arrays.equals(kindle, frozen))
                .as("Kindle image while the clock moves equals the image of its first instant "
                        + "(clock widget and footer must show the same minute)")
                .isTrue();
    }

    /** RenderService as CDI would build it: the registry and the application clock injected. */
    private static RenderService service(Clock clock) throws Exception {
        RenderService service = new RenderService();
        set(service, "registry", RenderFixtures.registry());
        set(service, "clock", clock);
        Method init = RenderService.class.getDeclaredMethod("init");
        init.setAccessible(true);
        init.invoke(service);
        return service;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
