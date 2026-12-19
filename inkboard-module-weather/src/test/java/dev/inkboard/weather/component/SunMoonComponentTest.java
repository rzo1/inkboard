package dev.inkboard.weather.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.weather.WeatherModule;
import dev.inkboard.weather.widget.SunMoonWidget;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.json.Json;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Module;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * {@code weather.sunmoon} wired by the container: the widget is an application-scoped CDI bean that the core
 * finds through {@code Instance<WidgetType>} next to the module bean, without any other weather bean (it needs no
 * station, no forecast, no database and no network), and the proxied bean renders like the plain object.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class SunMoonComponentTest {

    @Inject
    private Instance<WidgetType> widgetTypes;

    @Inject
    private Instance<InkboardModule> modules;

    @Inject
    private SunMoonWidget widget;

    @Module
    @Classes(cdi = true, value = {WeatherModule.class, SunMoonWidget.class})
    public WebApp app() {
        return new WebApp().contextRoot("sunmoon");
    }

    @Test
    void theWidgetIsDiscoveredAsAWidgetTypeOfTheWeatherModule() {
        Map<String, WidgetType> byId = widgetTypes.stream()
                .collect(Collectors.toMap(WidgetType::id, Function.identity()));
        assertThat(byId).containsKey(SunMoonWidget.ID);
        assertThat(SunMoonWidget.ID).startsWith(WeatherModule.ID + ".");
        assertThat(modules.stream().map(InkboardModule::id)).contains(WeatherModule.ID);
        WidgetType type = byId.get(SunMoonWidget.ID);
        assertThat(type.name().get(Locale.GERMAN)).isEqualTo("Sonne & Mond");
        assertThat(type.configSchema().toJson().getJsonArray("fields")).hasSize(8);
    }

    @Test
    void theContainerBeanRendersLikeThePlainObjectWithoutAnyDataSource() {
        RenderTarget target = new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), 49.076,
                9.146);
        Instant now = Instant.parse("2026-12-19T13:00:00Z");
        RenderContext ctx = RenderContext.builder(target).clock(Clock.fixed(now, ZoneOffset.UTC)).build();
        byte[] fromContainer = render(widget, ctx);
        byte[] plain = render(new SunMoonWidget(),
                RenderContext.builder(target).clock(Clock.fixed(now, ZoneOffset.UTC)).build());
        assertThat(fromContainer).isEqualTo(plain);
        assertThat(ctx.dataReports()).isEmpty();
    }

    private static byte[] render(WidgetType widget, RenderContext ctx) {
        BufferedImage canvas = new BufferedImage(536, 265, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setColor(ctx.palette().white());
            g.fillRect(0, 0, 536, 265);
            TextPainter.applyHints(g);
            Rectangle bounds = new Rectangle(0, 0, 536, 265);
            g.setClip(bounds);
            widget.render(g, bounds, widget.configSchema().resolve(Json.createObjectBuilder().build()), ctx);
        } finally {
            g.dispose();
        }
        return ((DataBufferByte) canvas.getRaster().getDataBuffer()).getData();
    }
}
