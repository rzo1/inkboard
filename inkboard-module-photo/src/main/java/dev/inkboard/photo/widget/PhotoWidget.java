package dev.inkboard.photo.widget;

import dev.inkboard.photo.PhotoModule;
import dev.inkboard.photo.convert.PhotoConversionService;
import dev.inkboard.photo.convert.PhotoConversions;
import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.store.PhotoLibrary;
import dev.inkboard.photo.store.PhotoRotationStore;
import dev.inkboard.photo.store.PhotoService;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigField;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.config.FieldType;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.PersonMarkers;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Widget {@code photo.daily} ("Foto des Tages" / "Photo of the day"): one of the uploaded photos, converted for the
 * widget's pixel size and the target's gray levels ({@link PhotoConversions}), with an optional caption band (caption,
 * date taken, person markers). Which photo: one per day without repeats until all were shown, the next one on every
 * device fetch, or a fixed one ({@link PhotoSelection}; the rotation's round is remembered in the database, per
 * target and widget instance). Only the device's own fetches ({@link RenderContext#deviceRender()}) advance and
 * store the rotation; previews (layout editor, also "preview at" another day, widget and photo previews) show it
 * without changing it. Deterministic for a given clock, target, data and rotation state.
 */
@ApplicationScoped
public class PhotoWidget implements WidgetType {

    public static final String ID = PhotoModule.ID + ".daily";

    private static final Logger LOG = LogManager.getLogger(PhotoWidget.class);

    @Inject
    private PhotoService service;

    @Inject
    private PhotoConversionService conversionService;

    @Inject
    private RefreshCounter counter;

    @Inject
    private PhotoRotationStore rotationStore;

    private PhotoLibrary library;
    private PhotoConversions conversions;
    private RotationMemory rotations;
    /** Used when the database memory fails: the rotation goes on in memory instead of breaking the render. */
    private final RotationMemory fallbackRotations = RotationMemory.inMemory();

    /** For CDI. */
    public PhotoWidget() {
    }

    /** Without CDI (tests, gallery): the rotation is remembered in memory. */
    public PhotoWidget(PhotoLibrary library, PhotoConversions conversions, RefreshCounter counter) {
        this(library, conversions, counter, RotationMemory.inMemory());
    }

    /** Without CDI, with a given rotation memory. */
    public PhotoWidget(PhotoLibrary library, PhotoConversions conversions, RefreshCounter counter,
            RotationMemory rotations) {
        this.library = library;
        this.conversions = conversions;
        this.counter = counter;
        this.rotations = rotations;
    }

    @PostConstruct
    void init() {
        library = service;
        conversions = conversionService.conversions();
        rotations = rotationStore;
    }

    /** The rotation memory, falling back to memory for a call that fails (database unavailable). */
    private final RotationMemory memory = new RotationMemory() {
        @Override
        public Optional<State> load(String key) {
            try {
                return rotations.load(key);
            } catch (RuntimeException e) {
                LOG.warn("Photo rotation state cannot be read, using memory: {}", e.toString());
                return fallbackRotations.load(key);
            }
        }

        @Override
        public void store(String key, State state) {
            fallbackRotations.store(key, state);
            try {
                rotations.store(key, state);
            } catch (RuntimeException e) {
                LOG.warn("Photo rotation state cannot be stored, using memory: {}", e.toString());
            }
        }
    };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return PhotoModule.text("widget.name");
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(2, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 8);
    }

    /**
     * The photo, album and tag options come from the database. The photo and album keep stale stored values (see
     * {@link #dataSelect}), the tags are a multi-select, which keeps them anyway.
     */
    @Override
    public ConfigSchema configSchema() {
        List<Photo> photos = List.of();
        List<String> albums = List.of();
        List<String> tags = List.of();
        try {
            if (service != null) {
                photos = service.photos();
                albums = service.albums();
                tags = service.tags();
            } else {
                photos = library.enabledPhotos();
            }
        } catch (RuntimeException e) {
            LOG.warn("Photos for the widget configuration unavailable: {}", e.toString());
        }
        return schema(photos, albums, tags);
    }

    static ConfigSchema schema(List<Photo> photos, List<String> albums, List<String> tags) {
        List<ConfigOption> photoOptions = new ArrayList<>();
        photoOptions.add(option("", "widget.photo.none"));
        for (Photo photo : photos) {
            photoOptions.add(new ConfigOption(photo.id(), label(photo)));
        }
        List<ConfigOption> albumOptions = new ArrayList<>();
        albumOptions.add(option("", "widget.album.all"));
        albums.forEach(album -> albumOptions.add(new ConfigOption(album, LocalizedText.same(album))));
        return ConfigSchema.builder()
                .select("mode", PhotoModule.text("widget.mode"), "day", List.of(
                        option("day", "widget.mode.day"),
                        option("refresh", "widget.mode.refresh"),
                        option("fixed", "widget.mode.fixed")))
                .field(dataSelect("photo", PhotoModule.text("widget.photo"), photoOptions))
                .field(dataSelect("album", PhotoModule.text("widget.album"), albumOptions))
                .multiSelect("tags", PhotoModule.text("widget.tags"), List.of(),
                        tags.stream().map(tag -> new ConfigOption(tag, LocalizedText.same(tag))).toList())
                .persons("persons", PhotoModule.text("widget.persons"), ConfigField.EmptyMeans.ALL)
                .select("fit", PhotoModule.text("widget.fit"), "fit", List.of(
                        option("fill", "widget.fit.fill"),
                        option("fit", "widget.fit.fit")))
                .bool("showCaption", PhotoModule.text("widget.showCaption"), true)
                .bool("showDate", PhotoModule.text("widget.showDate"), false)
                .bool("showPersons", PhotoModule.text("widget.showPersons"), true)
                .select("captionStyle", PhotoModule.text("widget.captionStyle"), "dark", List.of(
                        option("dark", "widget.captionStyle.dark"),
                        option("light", "widget.captionStyle.light")))
                .select("dither", PhotoModule.text("widget.dither"), "floyd", List.of(
                        option("floyd", "widget.dither.floyd"),
                        option("atkinson", "widget.dither.atkinson"),
                        option("off", "widget.dither.off")))
                .select("contrast", PhotoModule.text("widget.contrast"), "medium", List.of(
                        option("off", "widget.contrast.off"),
                        option("low", "widget.contrast.low"),
                        option("medium", "widget.contrast.medium"),
                        option("high", "widget.contrast.high")))
                .bool("sharpen", PhotoModule.text("widget.sharpen"), true)
                .build();
    }

    /**
     * A choice among data (photos, albums) with "" (none / all) as the default. A stored value whose photo or album
     * is gone (or that is missing from the options because they could not be loaded) is kept for rendering, so the
     * widget shows "photo not available" / "no matching photos" instead of silently widening to all photos.
     */
    private static ConfigField dataSelect(String key, LocalizedText label, List<ConfigOption> options) {
        return new ConfigField(key, FieldType.SELECT, label, null, Json.createValue(""), false, options, null, null,
                ConfigField.DEFAULT_TEXT_LENGTH).withStaleValuesKept();
    }

    /** "Caption" or "Foto vom 15.08.2025" / "Photo of 15/08/2025" or "Foto 1a2b3c4d". */
    private static LocalizedText label(Photo photo) {
        if (!photo.caption().isBlank()) {
            return LocalizedText.same(photo.caption());
        }
        if (photo.takenOn() != null) {
            return LocalizedText.of(
                    "Foto vom " + photo.takenOn().format(DateTimeFormatter.ofPattern("dd.MM.yyyy")),
                    "Photo of " + photo.takenOn().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")));
        }
        return LocalizedText.of("Foto " + photo.id().substring(0, 8), "Photo " + photo.id().substring(0, 8));
    }

    private static ConfigOption option(String value, String key) {
        return new ConfigOption(value, PhotoModule.text(key));
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        PhotoWidgetConfig settings = PhotoWidgetConfig.of(config);
        List<Photo> enabled = library.enabledPhotos();
        Optional<Photo> photo;
        if (settings.mode() == PhotoWidgetConfig.Mode.FIXED) {
            photo = enabled.stream().filter(p -> p.id().equals(settings.photoId())).findFirst();
            if (photo.isEmpty()) {
                info(g, bounds, ctx, settings.photoId().isEmpty() ? "empty.noFixed" : "empty.fixedMissing");
                return;
            }
        } else {
            List<Photo> eligible = PhotoSelection.eligible(enabled, settings);
            if (eligible.isEmpty()) {
                info(g, bounds, ctx, library.count() == 0 ? "empty.none" : "empty.noMatch");
                return;
            }
            String target = ctx.targetId().orElse("");
            // the instance id (when the core renders a stored layout) keeps two equal widgets on one target apart
            String instance = ctx.widgetId().orElse("");
            String seed = instance.isEmpty() ? target + "|" + settings.selectionKey()
                    : target + "|" + instance + "|" + settings.selectionKey();
            String key = settings.mode().name() + '|' + seed;
            long step = settings.mode() == PhotoWidgetConfig.Mode.REFRESH && eligible.size() > 1
                    ? counter.next(instance.isEmpty() ? config.toString() + '|' + bounds.width + 'x' + bounds.height
                            : "widget|" + instance + '|' + settings.selectionKey(), ctx) : 0;
            // only the device's own fetch moves the rotation on; previews show it without changing it
            photo = PhotoSelection.pick(eligible, settings, ctx.today(), step, seed, key, memory,
                    ctx.deviceRender());
        }
        drawPhoto(g, bounds, photo.orElseThrow(), settings, library, conversions, ctx);
    }

    private static void info(Graphics2D g, Rectangle bounds, RenderContext ctx, String key) {
        NoticeBox.paintInfo(g, bounds, ctx, PhotoModule.texts().get(ctx.locale(), key + ".title"),
                PhotoModule.texts().get(ctx.locale(), key + ".detail"));
    }

    /**
     * Draws one photo as the widget does (also the admin preview of a single photo): the converted gray picture at
     * the exact pixel position of {@code bounds}, then the caption band.
     */
    static void drawPhoto(Graphics2D g, Rectangle bounds, Photo photo, PhotoWidgetConfig settings,
            PhotoLibrary library, PhotoConversions conversions, RenderContext ctx) {
        byte[] gray;
        try {
            gray = conversions.gray(photo, bounds.width, bounds.height, ctx.palette(), settings.options(), library,
                    ctx.deviceRender());
        } catch (RuntimeException e) {
            LOG.warn("Photo {} cannot be converted: {}", photo.id(), e.toString());
            NoticeBox.paint(g, bounds, ctx, PhotoModule.texts().get(ctx.locale(), "error.title"),
                    PhotoModule.texts().get(ctx.locale(), "error.detail"));
            return;
        }
        BufferedImage image = new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_BYTE_GRAY);
        System.arraycopy(gray, 0, ((DataBufferByte) image.getRaster().getDataBuffer()).getData(), 0, gray.length);
        // 1:1 at integer coordinates: a gray-to-gray copy, every pixel stays exactly one of the palette's levels
        g.drawImage(image, bounds.x, bounds.y, null);
        caption(g, bounds, photo, settings, ctx);
    }

    /** What the caption band shows: the text (may be empty) and the persons. */
    record CaptionContent(String text, List<Person> persons) {

        boolean isEmpty() {
            return text.isEmpty() && persons.isEmpty();
        }
    }

    static CaptionContent captionContent(Photo photo, PhotoWidgetConfig settings, RenderContext ctx) {
        List<String> parts = new ArrayList<>();
        if (settings.showCaption() && !photo.caption().isBlank()) {
            parts.add(photo.caption().strip());
        }
        if (settings.showDate() && photo.takenOn() != null) {
            parts.add(photo.takenOn().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)
                    .withLocale(ctx.locale())));
        }
        List<Person> persons = settings.showPersons()
                ? ctx.persons().stream().filter(person -> photo.persons().contains(person.id())).toList()
                : List.of();
        return new CaptionContent(String.join(" · ", parts), persons);
    }

    /**
     * The caption band at the bottom of the photo: at most two lines (shrunk, then cut with "…"), person markers on
     * the right. Left out if it would take more than {@value #MAX_BAND_SHARE} of the widget's height.
     *
     * @return the band's rectangle, or {@code null} if none was drawn
     */
    static Rectangle caption(Graphics2D g, Rectangle bounds, Photo photo, PhotoWidgetConfig settings,
            RenderContext ctx) {
        CaptionContent content = captionContent(photo, settings, ctx);
        if (content.isEmpty()) {
            return null;
        }
        int pad = Math.max(2, ctx.px(10));
        float maxSize = ctx.px(28);
        float minSize = ctx.px(18);
        float size = Math.max(minSize, Math.min(maxSize, bounds.height / 14f));
        g.setFont(ctx.fonts().regular(size));
        FontMetrics metrics = g.getFontMetrics();
        int marker = content.persons().isEmpty() ? 0
                : Math.min(PersonMarkers.size(ctx), Math.max(ctx.px(20), metrics.getHeight()));
        int markersWidth = content.persons().isEmpty() ? 0
                : content.persons().size() * (marker + ctx.px(6)) + pad;
        // as many markers as fit into half the width
        List<Person> persons = content.persons();
        while (!persons.isEmpty() && markersWidth > bounds.width / 2) {
            persons = persons.subList(0, persons.size() - 1);
            markersWidth = persons.isEmpty() ? 0 : persons.size() * (marker + ctx.px(6)) + pad;
        }
        int textWidth = bounds.width - 2 * pad - markersWidth;
        String text = TextPainter.displayable(content.text(), g.getFont());
        List<String> lines = text.isEmpty() || textWidth < ctx.px(40) ? List.of()
                : TextPainter.wrap(text, metrics, textWidth, ctx.locale());
        int maxLines = 2;
        int lineHeight = metrics.getHeight();
        int bandHeight = Math.max(Math.min(lines.size(), maxLines) * lineHeight, persons.isEmpty() ? 0 : marker)
                + 2 * pad;
        if (bandHeight > bounds.height * MAX_BAND_SHARE && lines.size() > 1) {
            maxLines = 1;
            bandHeight = Math.max(lineHeight, persons.isEmpty() ? 0 : marker) + 2 * pad;
        }
        if (bandHeight > bounds.height * MAX_BAND_SHARE || (lines.isEmpty() && persons.isEmpty())) {
            return null;
        }
        Rectangle band = new Rectangle(bounds.x, bounds.y + bounds.height - bandHeight, bounds.width, bandHeight);
        boolean dark = settings.captionStyle() == PhotoWidgetConfig.CaptionStyle.DARK;
        g.setColor(dark ? ctx.palette().black() : ctx.palette().white());
        g.fill(band);
        if (!dark) {
            g.setColor(ctx.palette().black());
            g.fillRect(band.x, band.y, band.width, Math.max(1, ctx.px(2)));
        }
        if (!lines.isEmpty()) {
            List<String> shown = lines.size() > maxLines ? new ArrayList<>(lines.subList(0, maxLines)) : lines;
            if (lines.size() > maxLines) {
                shown.set(maxLines - 1, TextPainter.truncated(shown.get(maxLines - 1), metrics, textWidth));
            }
            g.setColor(dark ? ctx.palette().white() : ctx.palette().black());
            int textHeight = shown.size() * lineHeight;
            int y = band.y + (band.height - textHeight) / 2;
            for (String line : shown) {
                TextPainter.drawString(g, TextPainter.ellipsize(line, metrics, textWidth), band.x + pad,
                        y + metrics.getAscent());
                y += lineHeight;
            }
        }
        int x = band.x + band.width - pad - marker;
        int markerY = band.y + (band.height - marker) / 2;
        for (int i = persons.size() - 1; i >= 0; i--) {
            if (dark) {
                // a white disc behind the marker so dark markers stay visible on the black band
                g.setColor(ctx.palette().white());
                g.fillOval(x - 1, markerY - 1, marker + 2, marker + 2);
            }
            PersonMarkers.paint(g, persons.get(i), x, markerY, marker, ctx);
            x -= marker + ctx.px(6);
        }
        return band;
    }

    /** Largest share of the widget's height the caption band may take. */
    static final double MAX_BAND_SHARE = 0.4;

    /**
     * The same widget showing one given photo whatever the selection (enabled or not): the admin API's preview of a
     * photo for a target and widget size, through the core's render pipeline and the same conversion path.
     */
    public WidgetType preview(Photo photo) {
        PhotoWidget self = this;
        return new WidgetType() {
            @Override
            public String id() {
                return ID;
            }

            @Override
            public LocalizedText name() {
                return self.name();
            }

            @Override
            public ConfigSchema configSchema() {
                return schema(List.of(), List.of(), List.of());
            }

            @Override
            public GridSize minSize() {
                return self.minSize();
            }

            @Override
            public GridSize defaultSize() {
                return self.defaultSize();
            }

            @Override
            public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
                drawPhoto(g, bounds, photo, PhotoWidgetConfig.of(config), self.library, self.conversions, ctx);
            }
        };
    }
}
