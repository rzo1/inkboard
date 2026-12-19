package dev.inkboard.spi.render;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonRef;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Everything a widget may depend on besides its own data: the target, the clock, the battery
 * level reported by the device, fonts and the gray palette.
 *
 * <p>Widgets must take the time from {@link #clock()} (never from the system), so a page can be
 * rendered for any moment and tests are deterministic.
 *
 * <p>One context is created per rendered image. It is immutable except for the
 * {@linkplain #reportData data reports} that widgets add while the image is rendered; the core reads
 * them afterwards for the stale marker of the footer. Thread-safe.
 *
 * <p>The household's persons are part of the context ({@link #persons()}, {@link #person(PersonRef)}),
 * read once per render, so widgets draw person markers without database access of their own.
 *
 * <p>Later milestones add further lookups as new methods; existing widgets are not affected.
 */
public final class RenderContext {

    /** Width in pixels of the reference device (Kindle Paperwhite 3) that sizes are designed for. */
    public static final int REFERENCE_WIDTH = 1072;

    private final RenderTarget target;
    private final String targetId;
    private final Clock clock;
    private final Integer batteryLevel;
    private final Boolean charging;
    private final Instant lastSeen;
    private final boolean deviceRender;
    private final Fonts fonts;
    private final GrayPalette palette;
    private final Map<Long, Person> persons;
    private final Map<String, DataReport> reports;
    private final String widgetId;

    private RenderContext(Builder builder) {
        this.target = builder.target;
        this.targetId = builder.targetId;
        this.clock = builder.clock;
        this.batteryLevel = builder.batteryLevel;
        this.charging = builder.charging;
        this.lastSeen = builder.lastSeen;
        this.deviceRender = builder.deviceRender;
        this.fonts = builder.fonts;
        this.palette = new GrayPalette(target.grayLevels());
        this.persons = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(builder.persons));
        this.reports = new LinkedHashMap<>();
        this.widgetId = null;
    }

    /** The same render for one widget instance; shares the data reports with {@code base}. */
    private RenderContext(RenderContext base, String widgetId) {
        this.target = base.target;
        this.targetId = base.targetId;
        this.clock = base.clock;
        this.batteryLevel = base.batteryLevel;
        this.charging = base.charging;
        this.lastSeen = base.lastSeen;
        this.deviceRender = base.deviceRender;
        this.fonts = base.fonts;
        this.palette = base.palette;
        this.persons = base.persons;
        this.reports = base.reports;
        this.widgetId = widgetId;
    }

    /**
     * This context for the widget instance {@code id} (the core passes it to each widget it renders): everything
     * is the same, including the data reports, which still go to this render's footer.
     */
    public RenderContext forWidget(String id) {
        return Objects.equals(id, widgetId) ? this : new RenderContext(this, id);
    }

    /**
     * Id of the widget instance being rendered (stable while the widget stays on its page), if the core knows it;
     * empty for renders outside a stored layout (tests, gallery, previews of a widget type). Widgets with state
     * of their own (for example a rotation) key it by this id, so two equal widgets on one target do not share it.
     */
    public Optional<String> widgetId() {
        return Optional.ofNullable(widgetId);
    }

    /** Starts a context for a target with the system clock, no battery level and the bundled fonts. */
    public static Builder builder(RenderTarget target) {
        return new Builder(target);
    }

    public RenderTarget target() {
        return target;
    }

    /**
     * Id of the configured target (device) this image is rendered for, if it is one. Modules use it
     * for per-target settings (for example the weather station chosen for a device). Empty for
     * images that do not belong to a stored target (tests, gallery).
     */
    public Optional<String> targetId() {
        return Optional.ofNullable(targetId);
    }

    public Locale locale() {
        return target.locale();
    }

    public ZoneId zone() {
        return target.zone();
    }

    public Clock clock() {
        return clock;
    }

    /** The current moment of {@link #clock()} in the target's time zone. */
    public ZonedDateTime now() {
        return clock.instant().atZone(target.zone());
    }

    /** Today in the target's time zone. */
    public LocalDate today() {
        return now().toLocalDate();
    }

    /** Battery charge in percent (0..100) as last reported by the device, if known. */
    public OptionalInt batteryLevel() {
        return batteryLevel == null ? OptionalInt.empty() : OptionalInt.of(batteryLevel);
    }

    /** Whether the device was charging when it last reported, if known. */
    public Optional<Boolean> charging() {
        return Optional.ofNullable(charging);
    }

    /** When the device fetched an image before this one, if ever. */
    public Optional<Instant> lastSeen() {
        return Optional.ofNullable(lastSeen);
    }

    /**
     * True only when the image is rendered for the device itself (the Kindle endpoint); false for
     * previews, admin renders, tests and the gallery. Widgets with per-fetch state (for example a
     * rotation "on every refresh") advance it only on device renders.
     */
    public boolean deviceRender() {
        return deviceRender;
    }

    public Fonts fonts() {
        return fonts;
    }

    public GrayPalette palette() {
        return palette;
    }

    /** All persons of the household (active and inactive), by sort order. */
    public List<Person> persons() {
        return List.copyOf(persons.values());
    }

    /** The person with this id; empty if it does not exist (any more). */
    public Optional<Person> person(long id) {
        return Optional.ofNullable(persons.get(id));
    }

    /**
     * The person a reference points to; empty for {@link PersonRef#SHARED} and for a person that
     * does not exist any more (a widget then draws the item as shared).
     */
    public Optional<Person> person(PersonRef ref) {
        return ref == null || ref.isShared() ? Optional.empty() : person(ref.id());
    }

    /**
     * Tells the core how old the data is that the widget has just rendered. Call it once per data
     * source and render, with the time of the last <em>successful</em> fetch (also when the widget
     * shows cached data because the latest fetch failed). When {@code dataTime + expectedMaxAge} is
     * before the render time, the footer of the image shows a stale marker such as "Wetter 3 h alt".
     * Widgets that render nothing fetched (clock, notes) do not report.
     *
     * @param sourceId       stable id {@code "<module id>.<name>"}, for example {@code "weather.mosmix"}
     * @param label          short name of the source for the marker ("Wetter" / "Weather")
     * @param dataTime       when the shown data was fetched
     * @param expectedMaxAge how old the data may get before it counts as stale
     */
    public void reportData(String sourceId, LocalizedText label, Instant dataTime, Duration expectedMaxAge) {
        DataReport report = new DataReport(sourceId, label, dataTime, expectedMaxAge);
        synchronized (reports) {
            // several widgets of one source: the oldest data decides
            reports.merge(sourceId, report, (old, fresh) -> fresh.dataTime().isBefore(old.dataTime()) ? fresh : old);
        }
    }

    /** All data reports of this render so far, one per source, in the order of the first report. */
    public List<DataReport> dataReports() {
        synchronized (reports) {
            return List.copyOf(reports.values());
        }
    }

    /** The reports whose data is stale at the render time ({@link #clock()}). */
    public List<DataReport> staleData() {
        Instant now = clock.instant();
        return dataReports().stream().filter(report -> report.isStale(now)).toList();
    }

    /**
     * Factor between this target and the reference device: sizes designed for a 1072 pixel wide
     * canvas are multiplied by it ({@code shorter canvas side / 1072}).
     */
    public double scale() {
        return Math.min(target.width(), target.height()) / (double) REFERENCE_WIDTH;
    }

    /** A length designed for the reference device, scaled to this target, at least 1 pixel. */
    public int px(double referencePixels) {
        return Math.max(1, (int) Math.round(referencePixels * scale()));
    }

    public static final class Builder {

        private final RenderTarget target;
        private String targetId;
        private Clock clock = Clock.systemUTC();
        private Integer batteryLevel;
        private Boolean charging;
        private Instant lastSeen;
        private boolean deviceRender;
        private Fonts fonts = BundledFonts.get();
        private final Map<Long, Person> persons = new LinkedHashMap<>();

        private Builder(RenderTarget target) {
            this.target = Objects.requireNonNull(target, "target");
        }

        /** @param value id of the stored target, or {@code null} */
        public Builder targetId(String value) {
            this.targetId = value;
            return this;
        }

        public Builder clock(Clock value) {
            this.clock = Objects.requireNonNull(value, "clock");
            return this;
        }

        /** @param value percent 0..100, or {@code null} if unknown */
        public Builder batteryLevel(Integer value) {
            if (value != null && (value < 0 || value > 100)) {
                throw new IllegalArgumentException("Battery level out of range: " + value);
            }
            this.batteryLevel = value;
            return this;
        }

        /** @param value charging state, or {@code null} if unknown */
        public Builder charging(Boolean value) {
            this.charging = value;
            return this;
        }

        public Builder lastSeen(Instant value) {
            this.lastSeen = value;
            return this;
        }

        /** @param value whether this render is the device's fetch (see {@link RenderContext#deviceRender()}) */
        public Builder deviceRender(boolean value) {
            this.deviceRender = value;
            return this;
        }

        public Builder fonts(Fonts value) {
            this.fonts = Objects.requireNonNull(value, "fonts");
            return this;
        }

        /** The household's persons, in the order {@link RenderContext#persons()} returns them. */
        public Builder persons(Collection<Person> value) {
            persons.clear();
            for (Person person : value) {
                persons.put(person.id(), person);
            }
            return this;
        }

        public RenderContext build() {
            return new RenderContext(this);
        }
    }
}
