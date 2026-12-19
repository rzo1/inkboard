package dev.inkboard.core.render;

import dev.inkboard.core.StartupTask;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Renders targets to PNG with the application's clock: the entry point of the Kindle endpoint and
 * of the previews. Also prepares Java2D at startup (bundled font, image plugins).
 */
@ApplicationScoped
public class RenderService implements StartupTask {

    private static final Logger LOG = LogManager.getLogger(RenderService.class);

    @Inject
    private ModuleRegistry registry;

    @Inject
    private Clock clock;

    /** {@code null} only where the service is built by hand (render tests): then no persons. */
    @Inject
    private PersonDirectory persons;

    private PageRenderer renderer;

    @PostConstruct
    void init() {
        renderer = new PageRenderer(registry);
    }

    @Override
    public int order() {
        return 30;
    }

    /** Registers the bundled font and the image plugins (TwelveMonkeys) of the web application. */
    @Override
    public void onStartup() {
        boolean registered = BundledFonts.get().register();
        // no disk cache files for image streams; everything is small and in memory
        ImageIO.setUseCache(false);
        ImageIO.scanForPlugins();
        LOG.info("Rendering ready: font '{}' {}, headless={}, image formats readable: {}", BundledFonts.FAMILY,
                registered ? "registered" : "already registered", java.awt.GraphicsEnvironment.isHeadless(),
                List.of(ImageIO.getReaderFormatNames()).stream().map(name -> name.toLowerCase(Locale.ROOT))
                        .distinct().sorted().toList());
    }

    /**
     * The render context of a target at the current time, with the telemetry stored for it
     * (battery level and charging state as last reported, last seen).
     */
    public RenderContext context(TargetEntity target) {
        return context(target, clock);
    }

    /**
     * The context of a target with another clock (preview with {@code at=...}), with the household's
     * persons as they are now.
     */
    public RenderContext context(TargetEntity target, Clock renderClock) {
        return context(target.getId(), TargetData.of(target), target.getLastBattery(), target.getLastCharging(),
                target.getLastSeenMs(), renderClock, currentPersons(), false);
    }

    /**
     * The context of the Kindle endpoint's render: as {@link #context(TargetEntity, Clock)}, marked as
     * the device's own fetch ({@link RenderContext#deviceRender()}). Previews never use it.
     */
    public RenderContext deviceContext(TargetEntity target, Clock renderClock) {
        return context(target.getId(), TargetData.of(target), target.getLastBattery(), target.getLastCharging(),
                target.getLastSeenMs(), renderClock, currentPersons(), true);
    }

    /** The household's persons as they are now (none where the service is built by hand). */
    public List<Person> currentPersons() {
        return persons == null ? List.of() : persons.persons();
    }

    /** {@link #context(TargetData, Integer, Boolean, Long, Clock, List)} without persons. */
    public static RenderContext context(TargetData target, Integer battery, Boolean charging, Long lastSeenMs,
            Clock clock) {
        return context(null, target, battery, charging, lastSeenMs, clock, List.of(), false);
    }

    /**
     * The render context of target data for any clock. The clock is read <em>once</em> here and the
     * context gets that instant as a fixed clock: one render is one instant (clock widget, footer,
     * stale marker and every other widget show the same time).
     */
    public static RenderContext context(TargetData target, Integer battery, Boolean charging, Long lastSeenMs,
            Clock clock, List<Person> persons) {
        return context(null, target, battery, charging, lastSeenMs, clock, persons, false);
    }

    /**
     * As {@link #context(TargetData, Integer, Boolean, Long, Clock)}, for a stored target: modules see its id
     * ({@link RenderContext#targetId()}) for per-target settings.
     */
    public static RenderContext context(String targetId, TargetData target, Integer battery, Boolean charging,
            Long lastSeenMs, Clock clock) {
        return context(targetId, target, battery, charging, lastSeenMs, clock, List.of(), false);
    }

    /** As {@link #context(String, TargetData, Integer, Boolean, Long, Clock)}, with the given persons. */
    public static RenderContext context(String targetId, TargetData target, Integer battery, Boolean charging,
            Long lastSeenMs, Clock clock, List<Person> persons) {
        return context(targetId, target, battery, charging, lastSeenMs, clock, persons, false);
    }

    private static RenderContext context(String targetId, TargetData target, Integer battery, Boolean charging,
            Long lastSeenMs, Clock clock, List<Person> persons, boolean deviceRender) {
        boolean turned = target.rotation() == 90 || target.rotation() == 270;
        Locale locale = TargetData.parseLocale(target.locale());
        ZoneId zone = TargetData.zoneOrDefault(target.timezone());
        RenderTarget renderTarget = new RenderTarget(turned ? target.height() : target.width(),
                turned ? target.width() : target.height(), target.rotation(), target.grayLevels(),
                locale == null ? Locale.GERMANY : locale,
                zone, target.latitude(), target.longitude());
        return RenderContext.builder(renderTarget)
                .targetId(targetId)
                .deviceRender(deviceRender)
                .clock(Clock.fixed(clock.instant(), clock.getZone()))
                .batteryLevel(battery)
                .charging(charging)
                .lastSeen(lastSeenMs == null ? null : Instant.ofEpochMilli(lastSeenMs))
                .persons(persons)
                .build();
    }

    /** The page layout (footer band, grid) of a target. */
    public static PageLayout layout(TargetData target) {
        return PageLayout.ofDevice(target.width(), target.height(), target.rotation(), target.footer());
    }

    /** A page as PNG in device orientation, with the target's footer. */
    public byte[] pagePng(List<WidgetData> widgets, RenderContext ctx, FooterSettings footer) {
        return GrayImages.toPng(renderer.renderPage(widgets, ctx, footer));
    }

    /**
     * @param deviceView {@code true}: as the device gets it (rotated); {@code false}: the logical
     *                   canvas before the final rotation (layout editor), otherwise identical
     */
    public byte[] pagePng(List<WidgetData> widgets, RenderContext ctx, FooterSettings footer, boolean deviceView) {
        return GrayImages.toPng(renderer.renderPage(widgets, ctx, footer, deviceView));
    }

    /** One widget alone as PNG. */
    public byte[] widgetPng(WidgetData widget, RenderContext ctx, FooterSettings footer) {
        return GrayImages.toPng(renderer.renderWidget(widget, ctx, footer));
    }

    /** One widget alone as PNG, drawn by the given (possibly unregistered) type. */
    public byte[] widgetPng(WidgetData widget, dev.inkboard.spi.WidgetType type, RenderContext ctx,
            FooterSettings footer) {
        return GrayImages.toPng(renderer.renderWidget(widget, type, ctx, footer));
    }

    /** The "no page configured" image of a target. */
    public byte[] noPagesPng(RenderContext ctx, FooterSettings footer) {
        return GrayImages.toPng(renderer.renderMessage(CoreMessages.get(ctx.locale(), "render.noPages.title"),
                CoreMessages.get(ctx.locale(), "render.noPages.text"), ctx, footer));
    }
}
