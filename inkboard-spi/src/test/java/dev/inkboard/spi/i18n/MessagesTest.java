package dev.inkboard.spi.i18n;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.junit.jupiter.api.Test;

class MessagesTest {

    private final Messages messages = Messages.load("i18n/test", MessagesTest.class.getClassLoader());

    @Test
    void readsUtf8BundlesPerLanguageWithGermanAsDefault() {
        assertThat(messages.get(Locale.GERMAN, "greeting", "Jürgen")).isEqualTo("Grüß dich, Jürgen!");
        assertThat(messages.get(Locale.ENGLISH, "greeting", "Jürgen")).isEqualTo("Hello, Jürgen!");
        assertThat(messages.get(Locale.FRENCH, "greeting", "Ana")).isEqualTo("Grüß dich, Ana!");
        assertThat(messages.get(Locale.ENGLISH, "onlyGerman")).isEqualTo("Nur Deutsch: äöüß");
        assertThat(messages.get(Locale.ENGLISH, "missing")).isEqualTo("??missing??");
        assertThat(messages.contains("greeting")).isTrue();
        assertThat(messages.text("plain").get(Locale.ENGLISH)).isEqualTo("Plain");
    }

    @Test
    void numbersAreFormattedForTheLanguage() {
        assertThat(messages.get(Locale.GERMAN, "decimal", 1.5)).isEqualTo("1,5");
        assertThat(messages.get(Locale.ENGLISH, "decimal", 1.5)).isEqualTo("1.5");
    }

    @Test
    void unsupportedLocalesFallBackToGerman() {
        assertThat(Messages.supported(Locale.US)).isEqualTo(Locale.US);
        assertThat(Messages.supported(Locale.ITALY)).isEqualTo(Locale.GERMAN);
        assertThat(Messages.supported(null)).isEqualTo(Locale.GERMAN);
    }
}
