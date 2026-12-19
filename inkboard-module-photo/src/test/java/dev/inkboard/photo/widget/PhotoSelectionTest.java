package dev.inkboard.photo.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.photo.store.Photo;
import jakarta.json.Json;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PhotoSelectionTest {

    static Photo photo(int n, String album, List<String> tags, List<Long> persons, boolean enabled) {
        String id = String.format("30000000-0000-4000-8000-%012d", n);
        return new Photo(id, "Foto " + n, null, album, tags, persons, enabled, 0.5, 0.5, 100, 100, 1, 0,
                Instant.EPOCH.plusSeconds(n), Instant.EPOCH);
    }

    static List<Photo> photos(int count) {
        List<Photo> photos = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            photos.add(photo(i, "", List.of(), List.of(), true));
        }
        return photos;
    }

    static PhotoWidgetConfig config(String json) {
        return PhotoWidgetConfig.of(Json.createReader(new java.io.StringReader(json)).readObject());
    }

    @Test
    void onePhotoPerDayWithoutRepeatsUntilAllWereShown() {
        List<Photo> photos = photos(7);
        PhotoWidgetConfig daily = config("{}");
        RotationMemory memory = RotationMemory.inMemory();
        LocalDate day = LocalDate.of(2026, 12, 19);
        String previous = null;
        for (int round = 0; round < 6; round++) {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < 7; i++) {
                Photo shown = PhotoSelection.pick(photos, daily, day, 0, "target-1|", memory).orElseThrow();
                // the same day shows the same photo again (previews, several fetches a day)
                assertThat(PhotoSelection.pick(photos, daily, day, 0, "target-1|", memory)).contains(shown);
                assertThat(seen.add(shown.id())).as("no repeat within round %d", round).isTrue();
                assertThat(shown.id()).as("no repeat across days").isNotEqualTo(previous);
                previous = shown.id();
                day = day.plusDays(1);
            }
            assertThat(seen).hasSize(7);
        }
    }

    @Test
    void theSelectionIsDeterministicAndDiffersBetweenTargets() {
        List<Photo> photos = photos(12);
        PhotoWidgetConfig daily = config("{}");
        List<String> kitchen = new ArrayList<>();
        List<String> kitchenAgain = new ArrayList<>();
        List<String> hall = new ArrayList<>();
        RotationMemory first = RotationMemory.inMemory();
        RotationMemory second = RotationMemory.inMemory();
        for (int i = 0; i < 24; i++) {
            LocalDate day = LocalDate.of(2026, 12, 1).plusDays(i);
            kitchen.add(PhotoSelection.pick(photos, daily, day, 0, "kitchen|", first).orElseThrow().id());
            hall.add(PhotoSelection.pick(photos, daily, day, 0, "hall|", first).orElseThrow().id());
            kitchenAgain.add(PhotoSelection.pick(photos, daily, day, 0, "kitchen|", second).orElseThrow().id());
        }
        assertThat(kitchenAgain).isEqualTo(kitchen);
        assertThat(kitchen).isNotEqualTo(hall);
    }

    @Test
    void theRefreshRotationUsesTheCounterTheSameWay() {
        List<Photo> photos = photos(4);
        PhotoWidgetConfig refresh = config("{\"mode\":\"refresh\"}");
        RotationMemory memory = RotationMemory.inMemory();
        LocalDate day = LocalDate.of(2026, 12, 19);
        for (long round = 0; round < 5; round++) {
            Set<String> seen = new HashSet<>();
            for (long counter = round * 4; counter < round * 4 + 4; counter++) {
                seen.add(PhotoSelection.pick(photos, refresh, day, counter, "t|", memory).orElseThrow().id());
            }
            assertThat(seen).hasSize(4);
        }
        // the day does not matter for "refresh": the same counter shows the same photo
        assertThat(PhotoSelection.pick(photos, refresh, day, 19, "t|", memory))
                .isEqualTo(PhotoSelection.pick(photos, refresh, day.plusDays(9), 19, "t|", memory));
    }

    @Test
    void roundsNeverStartWithThePhotoShownLast() {
        for (int count = 2; count < 9; count++) {
            List<Photo> photos = photos(count);
            RotationMemory memory = RotationMemory.inMemory();
            String previous = null;
            for (int step = 0; step < count * 40; step++) {
                String id = PhotoSelection.pick(photos, config("{\"mode\":\"refresh\"}"), LocalDate.EPOCH, step,
                        "seed" + count, memory).orElseThrow().id();
                assertThat(id).as("%d photos, step %d", count, step).isNotEqualTo(previous);
                previous = id;
            }
        }
    }

    @Test
    void uploadsDeletionsAndDisabledPhotosMidRoundNeverBringBackAPhotoOfTheRound() {
        List<Photo> photos = new ArrayList<>(photos(10));
        PhotoWidgetConfig daily = config("{}");
        RotationMemory memory = RotationMemory.inMemory();
        LocalDate day = LocalDate.of(2026, 3, 1);
        Set<String> shown = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            shown.add(PhotoSelection.pick(photos, daily, day, 0, "x|", memory).orElseThrow().id());
            day = day.plusDays(1);
        }
        // one shown photo and one not yet shown photo are deleted, two are uploaded
        String shownAndDeleted = shown.iterator().next();
        photos.removeIf(photo -> photo.id().equals(shownAndDeleted));
        Photo notShown = photos.stream().filter(photo -> !shown.contains(photo.id())).findFirst().orElseThrow();
        photos.remove(notShown);
        shown.remove(shownAndDeleted);
        photos.add(photo(11, "", List.of(), List.of(), true));
        photos.add(photo(12, "", List.of(), List.of(), true));
        while (shown.size() < photos.size()) {
            String id = PhotoSelection.pick(photos, daily, day, 0, "x|", memory).orElseThrow().id();
            assertThat(shown.add(id)).as("%s shown twice in one round", id).isTrue();
            day = day.plusDays(1);
        }
        assertThat(shown).hasSize(10);
    }

    @Test
    void whenThePhotoOfTheDayIsDeletedTheSameDayShowsAnother() {
        List<Photo> photos = new ArrayList<>(photos(3));
        PhotoWidgetConfig daily = config("{}");
        RotationMemory memory = RotationMemory.inMemory();
        LocalDate day = LocalDate.of(2026, 3, 1);
        Photo today = PhotoSelection.pick(photos, daily, day, 0, "x|", memory).orElseThrow();
        photos.remove(today);
        Photo replacement = PhotoSelection.pick(photos, daily, day, 0, "x|", memory).orElseThrow();
        assertThat(replacement).isNotEqualTo(today);
        assertThat(PhotoSelection.pick(photos, daily, day, 0, "x|", memory)).contains(replacement);
    }

    @Test
    void albumTagsAndPersonsFilterAndDisabledPhotosNeverShow() {
        List<Photo> photos = List.of(
                photo(1, "Urlaub", List.of("meer"), List.of(1L), true),
                photo(2, "Urlaub", List.of("berge"), List.of(2L), true),
                photo(3, "", List.of("meer"), List.of(), true),
                photo(4, "Urlaub", List.of("meer"), List.of(1L), false));
        assertThat(PhotoSelection.eligible(photos, config("{\"album\":\"Urlaub\"}"))).extracting(Photo::caption)
                .containsExactly("Foto 1", "Foto 2");
        assertThat(PhotoSelection.eligible(photos, config("{\"tags\":[\"meer\"]}"))).extracting(Photo::caption)
                .containsExactly("Foto 1", "Foto 3");
        assertThat(PhotoSelection.eligible(photos, config("{\"persons\":[\"2\"]}"))).extracting(Photo::caption)
                .containsExactly("Foto 2");
        assertThat(PhotoSelection.eligible(photos, config("{\"album\":\"Urlaub\",\"tags\":[\"berge\",\"meer\"],"
                + "\"persons\":[\"1\"]}"))).extracting(Photo::caption).containsExactly("Foto 1");
        assertThat(PhotoSelection.eligible(photos, config("{\"album\":\"Keins\"}"))).isEmpty();
    }

    @Test
    void aFixedPhotoIsAlwaysTheSame() {
        List<Photo> photos = photos(3);
        PhotoWidgetConfig fixed = config("{\"mode\":\"fixed\",\"photo\":\"" + photos.get(1).id() + "\"}");
        for (int i = 0; i < 10; i++) {
            assertThat(PhotoSelection.pick(photos, fixed, LocalDate.of(2026, 1, 1).plusDays(i), i, "x"))
                    .contains(photos.get(1));
        }
        assertThat(PhotoSelection.pick(photos, config("{\"mode\":\"fixed\"}"), LocalDate.of(2026, 1, 1), 0, "x"))
                .isEmpty();
    }

    @Test
    void aDeletedAlbumOrFixedPhotoIsKeptByTheSchemaAndMatchesNothing() {
        // no options at all (database unavailable, or the gallery without CDI): the stored choice still counts
        var schema = PhotoWidget.schema(List.of(), List.of(), List.of());
        var resolved = schema.resolve(Json.createObjectBuilder().add("mode", "fixed")
                .add("photo", "30000000-0000-4000-8000-000000000099").add("album", "weihnachten").build());
        assertThat(resolved.getString("photo")).isEqualTo("30000000-0000-4000-8000-000000000099");
        assertThat(resolved.getString("album")).isEqualTo("weihnachten");
        PhotoWidgetConfig config = PhotoWidgetConfig.of(resolved);
        assertThat(PhotoSelection.eligible(photos(3), config)).isEmpty();
        assertThat(PhotoSelection.pick(photos(3), config, LocalDate.EPOCH, 0, "x", RotationMemory.inMemory()))
                .isEmpty();
        // saving still needs an existing photo and album
        assertThat(schema.validate(resolved)).hasSize(2);
    }

    /** A memory that counts its writes. */
    static final class CountingMemory implements RotationMemory {
        final RotationMemory inner = RotationMemory.inMemory();
        int stores;

        @Override
        public java.util.Optional<State> load(String key) {
            return inner.load(key);
        }

        @Override
        public void store(String key, State state) {
            stores++;
            inner.store(key, state);
        }
    }

    @Test
    void aPreviewNeverStoresAndShowsWhatTheDeviceWillShow() {
        List<Photo> photos = photos(5);
        PhotoWidgetConfig daily = config("{}");
        LocalDate day = LocalDate.of(2026, 12, 19);
        String key = "DAY|kitchen|w1|";

        // the device's sequence without any previews
        RotationMemory control = RotationMemory.inMemory();
        List<String> expected = new ArrayList<>();
        for (int d = 0; d < 8; d++) {
            expected.add(PhotoSelection.pick(photos, daily, day.plusDays(d), 0, "kitchen|", key, control, true)
                    .orElseThrow().id());
        }

        CountingMemory memory = new CountingMemory();
        // a preview before the device ever fetched: nothing stored
        PhotoSelection.pick(photos, daily, day, 0, "kitchen|", key, memory, false).orElseThrow();
        assertThat(memory.stores).isZero();
        assertThat(memory.load(key)).isEmpty();
        List<String> actual = new ArrayList<>();
        for (int d = 0; d < 8; d++) {
            actual.add(PhotoSelection.pick(photos, daily, day.plusDays(d), 0, "kitchen|", key, memory, true)
                    .orElseThrow().id());
            int stores = memory.stores;
            var stored = memory.load(key);
            // "preview at" today, in three days and in the past: same as the device for today, a forecast for
            // later days, nothing stored
            assertThat(PhotoSelection.pick(photos, daily, day.plusDays(d), 0, "kitchen|", key, memory, false))
                    .map(Photo::id).contains(actual.get(d));
            Photo later = PhotoSelection.pick(photos, daily, day.plusDays(d + 3), 0, "kitchen|", key, memory, false)
                    .orElseThrow();
            if (d + 3 < expected.size()) {
                assertThat(later.id()).as("forecast for day %d", d + 3).isEqualTo(expected.get(d + 3));
            }
            PhotoSelection.pick(photos, daily, day.plusDays(d - 4), 0, "kitchen|", key, memory, false);
            assertThat(memory.stores).isEqualTo(stores);
            assertThat(memory.load(key)).isEqualTo(stored);
        }
        assertThat(actual).isEqualTo(expected);
    }
}
