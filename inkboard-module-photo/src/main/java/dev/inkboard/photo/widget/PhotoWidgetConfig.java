package dev.inkboard.photo.widget;

import dev.inkboard.photo.convert.ConversionOptions;
import dev.inkboard.spi.person.PersonRef;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The resolved configuration of a {@code photo.daily} widget (every key present, see
 * {@link PhotoWidget#configSchema()}).
 *
 * @param mode         one photo per day, the next photo on every device fetch, or one fixed photo
 * @param photoId      the fixed photo ({@code ""} for none)
 * @param album        only photos of this album ({@code ""}: all)
 * @param tags         only photos with one of these tags (empty: no tag filter)
 * @param persons      only photos showing one of these persons (empty: no person filter)
 * @param options      fill/fit, dithering, contrast, sharpening (focal point from the photo)
 * @param showCaption  caption band with the photo's caption
 * @param showDate     the date taken in the caption band
 * @param showPersons  person markers of the persons on the photo in the caption band
 * @param captionStyle white text on black or black text on white
 */
public record PhotoWidgetConfig(Mode mode, String photoId, String album, List<String> tags, List<Long> persons,
        ConversionOptions options, boolean showCaption, boolean showDate, boolean showPersons,
        CaptionStyle captionStyle) {

    public PhotoWidgetConfig {
        tags = List.copyOf(tags);
        persons = List.copyOf(persons);
    }

    public enum Mode {
        /** One photo per day, a new one every day, no repeats until all were shown. */
        DAY,
        /** The next photo with every image the device fetches. */
        REFRESH,
        /** Always the same photo. */
        FIXED
    }

    public enum CaptionStyle {
        /** White text on a black band. */
        DARK,
        /** Black text on a white band. */
        LIGHT
    }

    public static PhotoWidgetConfig of(JsonObject config) {
        List<String> tags = new ArrayList<>();
        if (config.get("tags") instanceof JsonArray array) {
            for (JsonValue tag : array) {
                if (tag instanceof JsonString text) {
                    tags.add(text.getString());
                }
            }
        }
        List<Long> persons = new ArrayList<>();
        if (config.get("persons") instanceof JsonArray array) {
            for (JsonValue person : array) {
                if (person instanceof JsonString text) {
                    PersonRef.parseId(text.getString()).filter(ref -> !ref.isShared())
                            .ifPresent(ref -> persons.add(ref.id()));
                }
            }
        }
        Mode mode = switch (config.getString("mode", "day")) {
            case "refresh" -> Mode.REFRESH;
            case "fixed" -> Mode.FIXED;
            default -> Mode.DAY;
        };
        ConversionOptions options = new ConversionOptions(
                ConversionOptions.Fit.parse(config.getString("fit", "fit")),
                ConversionOptions.Dither.parse(config.getString("dither", "floyd")),
                ConversionOptions.Contrast.parse(config.getString("contrast", "medium")),
                config.getBoolean("sharpen", true), 0.5, 0.5);
        return new PhotoWidgetConfig(mode, config.getString("photo", ""), config.getString("album", ""), tags,
                persons, options, config.getBoolean("showCaption", true), config.getBoolean("showDate", false),
                config.getBoolean("showPersons", true),
                "light".equals(config.getString("captionStyle", "dark").toLowerCase(Locale.ROOT)) ? CaptionStyle.LIGHT
                        : CaptionStyle.DARK);
    }

    /** The part of the configuration that decides which photos take part (seed of the rotation). */
    String selectionKey() {
        return album + "|" + String.join(",", tags) + "|" + persons;
    }
}
