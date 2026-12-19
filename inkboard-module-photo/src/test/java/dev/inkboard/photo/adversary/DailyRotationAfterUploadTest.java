package dev.inkboard.photo.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.widget.PhotoSelection;
import dev.inkboard.photo.widget.PhotoWidgetConfig;
import jakarta.json.Json;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Adversary: spec "one photo per day ... rotates through enabled photos without repeats until all were shown". The
 * stateless permutation is re-derived from {@code epochDay / count}, so a single upload (count 10 -> 11) in the middle
 * of a cycle reshuffles everything: photos already shown in this round come back before the others were shown, often
 * on the very next day.
 */
class DailyRotationAfterUploadTest {

    private static Photo photo(int n) {
        Instant created = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(n);
        return new Photo(String.format("00000000-0000-0000-0000-%012d", n), "Foto " + n, null, "", List.of(),
                List.of(), true, 0.5, 0.5, 100, 100, 1, 0, created, created);
    }

    @Test
    void anUploadInTheMiddleOfARoundDoesNotRepeatPhotosOfThatRound() {
        PhotoWidgetConfig config = PhotoWidgetConfig.of(Json.createObjectBuilder().add("mode", "day").build());
        String seed = "target-1|" + "||[]";
        List<Photo> photos = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            photos.add(photo(i));
        }
        // a round starts on a day that is a multiple of 10 (the first day of a cycle)
        LocalDate day = LocalDate.ofEpochDay(20_440);
        Set<String> shown = new HashSet<>();
        List<String> sequence = new ArrayList<>();
        for (int d = 0; d < 4; d++) {
            String id = PhotoSelection.pick(photos, config, day, 0, seed).orElseThrow().id();
            sequence.add(id.substring(30));
            assertThat(shown.add(id)).as("no repeat inside a round before the upload").isTrue();
            day = day.plusDays(1);
        }
        photos.add(photo(10)); // the owner uploads one more photo
        while (shown.size() < photos.size()) {
            String id = PhotoSelection.pick(photos, config, day, 0, seed).orElseThrow().id();
            sequence.add(id.substring(30));
            assertThat(shown.add(id)).as("photo %s shown again before all %d photos were shown; days: %s",
                    id.substring(30), photos.size(), sequence).isTrue();
            day = day.plusDays(1);
        }
    }
}
