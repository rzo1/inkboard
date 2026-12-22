package dev.inkboard.core.target;

import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.spi.web.JsonRequests;
import jakarta.json.JsonObject;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.IllformedLocaleException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The editable properties of a target, validated. Pure logic.
 *
 * @param width          device resolution, horizontal pixels of the image the device fetches
 * @param height         device resolution, vertical pixels
 * @param rotation       clockwise degrees the page is turned on the device (0, 90, 180, 270); with
 *                       90 or 270 the page canvas is {@code height x width}
 * @param grayLevels     gray levels of the display, 2..256
 * @param locale         BCP 47 tag with language German or English
 * @param timezone       IANA zone id
 * @param latitude       location, or {@code null}; latitude and longitude only together
 * @param refreshSeconds how often the device should fetch a new image (hint for the device script)
 * @param footerEnabled  "last updated" footer on the images
 * @param footerCorner   corner of the footer: top-left, top-right, bottom-left, bottom-right
 * @param footerBattery  footer shows the battery level as well
 * @param quietHours     night quiet hours without wake-ups (battery), or {@code null} for none
 */
public record TargetData(String name, int width, int height, int rotation, int grayLevels, String locale,
        String timezone, Double latitude, Double longitude, int refreshSeconds, boolean footerEnabled,
        String footerCorner, boolean footerBattery, QuietHours quietHours) {

    public static final int DEFAULT_WIDTH = 1072;
    public static final int DEFAULT_HEIGHT = 1448;
    public static final int DEFAULT_GRAY_LEVELS = 16;
    public static final String DEFAULT_LOCALE = "de-DE";
    public static final String DEFAULT_TIMEZONE = "Europe/Berlin";
    /**
     * Every 30 minutes outside module refresh windows, to save battery. See guide/kindle.md, "Refresh and battery life".
     */
    public static final int DEFAULT_REFRESH_SECONDS = 1800;
    /** New targets do not wake up between 23:00 and 05:00 (unless a refresh window asks for it). */
    public static final QuietHours DEFAULT_QUIET_HOURS = new QuietHours(23 * 60, 5 * 60);

    static final int MIN_SIZE = 100;
    static final int MAX_SIZE = 4096;
    static final int MAX_NAME_LENGTH = 100;
    private static final Set<String> LANGUAGES = Set.of("de", "en");

    /** Without quiet hours (renderers and tests that do not care about the device schedule). */
    public TargetData(String name, int width, int height, int rotation, int grayLevels, String locale,
            String timezone, Double latitude, Double longitude, int refreshSeconds, boolean footerEnabled,
            String footerCorner, boolean footerBattery) {
        this(name, width, height, rotation, grayLevels, locale, timezone, latitude, longitude, refreshSeconds,
                footerEnabled, footerCorner, footerBattery, null);
    }

    /** The defaults of a new target (Kindle Paperwhite 3) with the given name. */
    public static TargetData defaults(String name) {
        return new TargetData(name, DEFAULT_WIDTH, DEFAULT_HEIGHT, 0, DEFAULT_GRAY_LEVELS, DEFAULT_LOCALE,
                DEFAULT_TIMEZONE, null, null, DEFAULT_REFRESH_SECONDS, FooterSettings.DEFAULT.enabled(),
                FooterSettings.DEFAULT.corner().id(), FooterSettings.DEFAULT.showBattery(), DEFAULT_QUIET_HOURS);
    }

    /**
     * Takes every property that is present in {@code json} from there and the rest from
     * {@code base}, then validates the result.
     *
     * @throws ApiException 400 {@code validation_failed} with one detail per problem
     */
    public static TargetData merge(TargetData base, JsonObject json) {
        Double latitude = json.containsKey("latitude") ? JsonRequests.number(json, "latitude") : base.latitude();
        Double longitude = json.containsKey("longitude") ? JsonRequests.number(json, "longitude") : base.longitude();
        TargetData data = new TargetData(
                json.containsKey("name") ? JsonRequests.string(json, "name") : base.name(),
                intOr(json, "width", base.width()),
                intOr(json, "height", base.height()),
                intOr(json, "rotation", base.rotation()),
                intOr(json, "grayLevels", base.grayLevels()),
                json.containsKey("locale") ? JsonRequests.string(json, "locale") : base.locale(),
                json.containsKey("timezone") ? JsonRequests.string(json, "timezone") : base.timezone(),
                latitude, longitude,
                intOr(json, "refreshSeconds", base.refreshSeconds()),
                boolOr(json, "footerEnabled", base.footerEnabled()),
                json.containsKey("footerCorner") ? JsonRequests.string(json, "footerCorner") : base.footerCorner(),
                boolOr(json, "footerBattery", base.footerBattery()),
                json.containsKey("quietHours") ? quietHours(json) : base.quietHours());
        List<String> problems = data.problems();
        if (!problems.isEmpty()) {
            throw new ApiException(400, "validation_failed", "The target is not valid", problems);
        }
        return data.normalized();
    }

    /**
     * {@code "quietHours": null} (none) or {@code {"start": "23:00", "end": "05:00"}}.
     *
     * @throws ApiException 400 {@code validation_failed} naming {@code quietHours}
     */
    static QuietHours quietHours(JsonObject json) {
        jakarta.json.JsonValue value = json.get("quietHours");
        if (value == null || value.getValueType() == jakarta.json.JsonValue.ValueType.NULL) {
            return null;
        }
        if (value.getValueType() != jakarta.json.JsonValue.ValueType.OBJECT) {
            throw quietProblem("quietHours: must be null or {start, end}");
        }
        JsonObject object = value.asJsonObject();
        int start = QuietHours.parseTime(object.containsKey("start") ? JsonRequests.string(object, "start") : null);
        int end = QuietHours.parseTime(object.containsKey("end") ? JsonRequests.string(object, "end") : null);
        if (start < 0 || end < 0) {
            throw quietProblem("quietHours: start and end must be times HH:MM (00:00-23:59)");
        }
        try {
            return new QuietHours(start, end);
        } catch (IllegalArgumentException e) {
            throw quietProblem(e.getMessage().replace("quiet hours:", "quietHours:"));
        }
    }

    private static ApiException quietProblem(String problem) {
        return new ApiException(400, "validation_failed", "The target is not valid", List.of(problem));
    }

    private static int intOr(JsonObject json, String key, int fallback) {
        Integer value = json.containsKey(key) ? JsonRequests.integer(json, key) : null;
        return value == null ? fallback : value;
    }

    private static boolean boolOr(JsonObject json, String key, boolean fallback) {
        Boolean value = json.containsKey(key) ? JsonRequests.bool(json, key) : null;
        return value == null ? fallback : value;
    }

    /** The footer of the rendered images. */
    public FooterSettings footer() {
        FooterSettings.Corner corner = FooterSettings.Corner.parse(footerCorner);
        return new FooterSettings(footerEnabled, corner == null ? FooterSettings.DEFAULT.corner() : corner,
                footerBattery);
    }

    /** What is wrong with this data, as {@code "<field>: <problem>"}; empty if valid. */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (name == null || name.isBlank()) {
            problems.add("name: required");
        } else if (name.strip().length() > MAX_NAME_LENGTH) {
            problems.add("name: at most " + MAX_NAME_LENGTH + " characters");
        } else if (name.chars().anyMatch(Character::isISOControl)) {
            problems.add("name: must not contain control characters");
        }
        if (width < MIN_SIZE || width > MAX_SIZE) {
            problems.add("width: must be between " + MIN_SIZE + " and " + MAX_SIZE);
        }
        if (height < MIN_SIZE || height > MAX_SIZE) {
            problems.add("height: must be between " + MIN_SIZE + " and " + MAX_SIZE);
        }
        if (rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270) {
            problems.add("rotation: must be 0, 90, 180 or 270");
        }
        if (grayLevels < 2 || grayLevels > 256) {
            problems.add("grayLevels: must be between 2 and 256");
        }
        if (parseLocale(locale) == null) {
            problems.add("locale: must be a language tag with language de or en, for example de-DE");
        }
        if (parseZone(timezone) == null) {
            problems.add("timezone: must be a time zone id such as Europe/Berlin");
        }
        if ((latitude == null) != (longitude == null)) {
            problems.add("latitude, longitude: only together");
        }
        if (latitude != null && !(latitude >= -90 && latitude <= 90)) {
            problems.add("latitude: must be between -90 and 90");
        }
        if (longitude != null && !(longitude >= -180 && longitude <= 180)) {
            problems.add("longitude: must be between -180 and 180");
        }
        if (refreshSeconds < 30 || refreshSeconds > 86_400) {
            problems.add("refreshSeconds: must be between 30 and 86400");
        }
        if (FooterSettings.Corner.parse(footerCorner) == null) {
            problems.add("footerCorner: must be top-left, top-right, bottom-left or bottom-right");
        }
        return problems;
    }

    private TargetData normalized() {
        return new TargetData(name.strip(), width, height, rotation, grayLevels, parseLocale(locale).toLanguageTag(),
                parseZone(timezone).getId(), latitude, longitude, refreshSeconds, footerEnabled,
                FooterSettings.Corner.parse(footerCorner).id(), footerBattery, quietHours);
    }

    /** The locale of a tag, or {@code null} if the tag is malformed or its language is not supported. */
    public static Locale parseLocale(String tag) {
        if (tag == null || tag.isBlank() || tag.length() > 35) {
            return null;
        }
        try {
            Locale locale = new Locale.Builder().setLanguageTag(tag.strip()).build();
            return LANGUAGES.contains(locale.getLanguage()) ? locale : null;
        } catch (IllformedLocaleException e) {
            return null;
        }
    }

    /** What the Kindle's {@code timezone_name} accepts: no leading/trailing or double slash, no {@code ..}. */
    private static final java.util.regex.Pattern DEVICE_ZONE =
            java.util.regex.Pattern.compile("(?!/)(?!.*//)(?!.*\\.\\.)(?!.*/$)[A-Za-z0-9_+/-]{1,64}");

    /**
     * The zone of an id, or {@code null} if it is not an IANA region id the device accepts: an
     * {@code Area/Location} id of the JDK's zone database, or {@code UTC} (no offsets such as
     * {@code +01:00}, no abbreviations such as {@code CET}; the device validates the zone it gets in
     * {@code X-Inkboard-Timezone} and would ignore anything else).
     */
    /** The zone of an id, or the default zone ({@value #DEFAULT_TIMEZONE}) if it is not valid; the one fallback used everywhere. */
    public static ZoneId zoneOrDefault(String id) {
        ZoneId zone = parseZone(id);
        return zone == null ? ZoneId.of(DEFAULT_TIMEZONE) : zone;
    }

    public static ZoneId parseZone(String id) {
        if (id == null) {
            return null;
        }
        String text = id.strip();
        if (!DEVICE_ZONE.matcher(text).matches() || !(text.contains("/") || "UTC".equals(text))
                || !ZoneId.getAvailableZoneIds().contains(text)) {
            return null;
        }
        try {
            return ZoneId.of(text);
        } catch (DateTimeException e) {
            return null;
        }
    }

    public static TargetData of(TargetEntity entity) {
        return new TargetData(entity.getName(), entity.getWidth(), entity.getHeight(), entity.getRotation(),
                entity.getGrayLevels(), entity.getLocale(), entity.getTimezone(), entity.getLatitude(),
                entity.getLongitude(), entity.getRefreshSeconds(), entity.isFooterEnabled(), entity.getFooterCorner(),
                entity.isFooterBattery(), entity.getQuietHours());
    }

    void applyTo(TargetEntity entity) {
        entity.setName(name);
        entity.setWidth(width);
        entity.setHeight(height);
        entity.setRotation(rotation);
        entity.setGrayLevels(grayLevels);
        entity.setLocale(locale);
        entity.setTimezone(timezone);
        entity.setLatitude(latitude);
        entity.setLongitude(longitude);
        entity.setRefreshSeconds(refreshSeconds);
        entity.setFooterEnabled(footerEnabled);
        entity.setFooterCorner(footerCorner);
        entity.setFooterBattery(footerBattery);
        entity.setQuietHours(quietHours);
    }
}
