package dev.inkboard.weather.dwd;

import java.util.Locale;

/** Source attribution that DWD Open Data requires on every rendering of its data. */
public final class DwdAttribution {

    public static final String GERMAN = "Quelle: Deutscher Wetterdienst";
    public static final String ENGLISH = "Source: Deutscher Wetterdienst";

    private DwdAttribution() {
    }

    /** English text for English locales, German otherwise (German is the default UI language). */
    public static String text(Locale locale) {
        return locale != null && "en".equals(locale.getLanguage()) ? ENGLISH : GERMAN;
    }
}
