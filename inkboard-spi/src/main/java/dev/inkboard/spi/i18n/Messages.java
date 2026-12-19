package dev.inkboard.spi.i18n;

import dev.inkboard.spi.LocalizedText;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * Message catalog of a module for rendered output and names: one UTF-8 properties file per
 * supported language, {@code <base>_de.properties} and {@code <base>_en.properties}.
 *
 * <p>Deliberately not {@code ResourceBundle}: no fallback to the JVM's default locale (rendering
 * must not depend on the machine) and no caching across class loaders.
 */
public final class Messages {

    /** German is the default language of Inkboard. */
    public static final Locale DEFAULT_LOCALE = Locale.GERMAN;

    /** Languages that have translations, default first. */
    public static final List<Locale> SUPPORTED_LOCALES = List.of(Locale.GERMAN, Locale.ENGLISH);

    private final String baseName;
    private final Map<String, Properties> byLanguage = new LinkedHashMap<>();

    private Messages(String baseName) {
        this.baseName = baseName;
    }

    /**
     * @param baseName resource path without language and extension, for example
     *                 {@code "dev/inkboard/calendar/messages"}
     * @param loader   class loader of the module that owns the files
     * @throws IllegalStateException if the file of a supported language is missing
     */
    public static Messages load(String baseName, ClassLoader loader) {
        Messages messages = new Messages(baseName);
        for (Locale locale : SUPPORTED_LOCALES) {
            String resource = baseName + "_" + locale.getLanguage() + ".properties";
            try (InputStream in = loader.getResourceAsStream(resource)) {
                if (in == null) {
                    throw new IllegalStateException("Message file not found: " + resource);
                }
                Properties properties = new Properties();
                try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    properties.load(reader);
                }
                messages.byLanguage.put(locale.getLanguage(), properties);
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot read " + resource, e);
            }
        }
        return messages;
    }

    /** The supported locale to use for a requested one: same language if supported, else German. */
    public static Locale supported(Locale requested) {
        if (requested != null) {
            for (Locale locale : SUPPORTED_LOCALES) {
                if (locale.getLanguage().equals(requested.getLanguage())) {
                    return requested;
                }
            }
        }
        return DEFAULT_LOCALE;
    }

    /** True if {@code key} exists in the default language. */
    public boolean contains(String key) {
        return byLanguage.get(DEFAULT_LOCALE.getLanguage()).containsKey(key);
    }

    /**
     * The message for {@code key} in the language of {@code locale} (German if that language is not
     * supported or the key is missing there), formatted with {@link MessageFormat} when arguments
     * are given. A key that does not exist at all gives {@code "??key??"}, never an exception.
     */
    public String get(Locale locale, String key, Object... args) {
        Locale effective = supported(locale);
        String pattern = byLanguage.get(effective.getLanguage()).getProperty(key);
        if (pattern == null) {
            pattern = byLanguage.get(DEFAULT_LOCALE.getLanguage()).getProperty(key);
        }
        if (pattern == null) {
            return "??" + key + "??";
        }
        if (args == null || args.length == 0) {
            return pattern;
        }
        return new MessageFormat(pattern, effective).format(args);
    }

    /** The unformatted message of {@code key} in all supported languages. */
    public LocalizedText text(String key) {
        Map<String, String> texts = new LinkedHashMap<>();
        for (Locale locale : SUPPORTED_LOCALES) {
            texts.put(locale.getLanguage(), get(locale, key));
        }
        return LocalizedText.of(texts);
    }

    @Override
    public String toString() {
        return "Messages[" + baseName + "]";
    }
}
