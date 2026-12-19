package dev.inkboard.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LocalizedTextTest {

    @Test
    void picksTheLanguageAndFallsBackToGermanThenToAnyLanguage() {
        LocalizedText text = LocalizedText.of("Wetter", "Weather");

        assertThat(text.get(Locale.GERMANY)).isEqualTo("Wetter");
        assertThat(text.get(Locale.UK)).isEqualTo("Weather");
        assertThat(text.get(Locale.FRENCH)).isEqualTo("Wetter");
        assertThat(text.get(null)).isEqualTo("Wetter");
        assertThat(LocalizedText.of(Map.of("EN", "only")).get(Locale.GERMAN)).isEqualTo("only");
    }

    @Test
    void valueSemanticsAndJson() {
        assertThat(LocalizedText.of("a", "b")).isEqualTo(LocalizedText.of(Map.of("de", "a", "en", "b")));
        assertThat(LocalizedText.same("km/h").asMap()).containsEntry("de", "km/h").containsEntry("en", "km/h");
        assertThat(LocalizedText.of("Grüße", "Greetings").toJson().toString())
                .isEqualTo("{\"de\":\"Grüße\",\"en\":\"Greetings\"}");
        assertThatThrownBy(() -> LocalizedText.of(Map.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void gridSizesStayInsideTheTwelveColumns() {
        assertThat(GridSize.of(12, 3)).isEqualTo(new GridSize(12, 3));
        assertThatThrownBy(() -> GridSize.of(13, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GridSize.of(0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GridSize.of(1, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
