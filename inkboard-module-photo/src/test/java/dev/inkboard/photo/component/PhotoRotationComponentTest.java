package dev.inkboard.photo.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.PageEntity;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.photo.Fixtures;
import dev.inkboard.photo.store.PhotoRotationStore;
import dev.inkboard.photo.web.PhotoResource;
import dev.inkboard.photo.widget.PhotoWidget;
import dev.inkboard.photo.widget.RotationMemory;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The rotation's round in the database: the Kindle image of a "one per day" widget goes through all photos without
 * repeats although a photo is uploaded in the middle of the round, and the state survives in {@code photo_rotation}
 * (old rows are pruned).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class PhotoRotationComponentTest extends PhotoComponentTestBase {

    @Inject
    private PhotoResource resource;

    @Inject
    private PhotoRotationStore store;

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    @Inject
    private Jdbc jdbc;

    @Inject
    private RenderService render;

    private String upload(String fixture, String type) {
        Response response = resource.upload(Fixtures.bytes(fixture), type, "", null);
        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(201);
        String entity = (String) response.getEntity();
        int at = entity.indexOf("\"id\":\"") + 6;
        return entity.substring(at, entity.indexOf('"', at));
    }

    private String currentPhoto() {
        return jdbc.queryOne("SELECT current_id FROM photo_rotation", rs -> rs.getString(1)).orElseThrow();
    }

    @Test
    void theKindleShowsEveryPhotoOnceAlthoughOneIsUploadedMidRound() {
        TestClock.reset();
        jdbc.update("DELETE FROM photo_rotation");
        jdbc.update("DELETE FROM photo_photo");
        List<String> ids = new ArrayList<>(List.of(upload("plain.jpg", "image/jpeg"),
                upload("orient6-gps.jpg", "image/jpeg"), upload("orient8.jpg", "image/jpeg")));
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Küche"), cipher.encrypt(token)).getId();
        targets.createPage(targetId, "Foto", List.of(new WidgetData(null, PhotoWidget.ID, 0, 0, 12, 8,
                "{\"mode\":\"day\",\"showCaption\":false}")));

        Set<String> shown = new HashSet<>();
        List<String> days = new ArrayList<>();
        for (int day = 0; day < 2; day++) {
            TestClock.set(TestClock.START.plus(Duration.ofDays(day)));
            byte[] png = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();
            // a second fetch the same day shows the same photo
            assertThat(kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png()).isEqualTo(png);
            days.add(currentPhoto());
            assertThat(shown.add(currentPhoto())).isTrue();
        }
        ids.add(upload("gray.jpg", "image/jpeg"));
        for (int day = 2; day < 4; day++) {
            TestClock.set(TestClock.START.plus(Duration.ofDays(day)));
            kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow();
            days.add(currentPhoto());
            assertThat(shown.add(currentPhoto())).as("days %s", days).isTrue();
        }
        assertThat(shown).containsExactlyInAnyOrderElementsOf(ids);
        TestClock.reset();
    }

    @Test
    void theStoreKeepsOneRowPerRotationAndPrunesUnusedOnes() {
        TestClock.reset();
        jdbc.update("DELETE FROM photo_rotation");
        store.store("DAY|a|", new RotationMemory.State(20_000, "id-1", 0, List.of("id-1")));
        store.store("DAY|a|", new RotationMemory.State(20_001, "id-2", 0, List.of("id-1", "id-2")));
        assertThat(store.load("DAY|a|")).contains(new RotationMemory.State(20_001, "id-2", 0,
                List.of("id-1", "id-2")));
        assertThat(store.load("DAY|b|")).isEmpty();
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM photo_rotation", rs -> rs.getLong(1))).contains(1L);

        // 100 days later another rotation is stored: the unused one is deleted
        TestClock.set(TestClock.START.plus(Duration.ofDays(100)));
        store.store("DAY|b|", new RotationMemory.State(20_100, "id-3", 4, List.of("id-3")));
        assertThat(store.load("DAY|a|")).isEmpty();
        assertThat(store.load("DAY|b|")).isPresent();
        TestClock.reset();
    }

    /** The whole stored rotation state ({@code photo_rotation}), to compare before and after previews. */
    private List<String> rotationRows() {
        return jdbc.query("SELECT rotation_key, step, current_id, round, shown FROM photo_rotation "
                + "ORDER BY rotation_key", rs -> rs.getString(1) + '|' + rs.getLong(2) + '|' + rs.getString(3) + '|'
                + rs.getLong(4) + '|' + rs.getString(5));
    }

    @Test
    void previewsOfThePageTheWidgetAndThePhotoNeverMoveTheKindlesRotation() {
        TestClock.reset();
        jdbc.update("DELETE FROM photo_rotation");
        jdbc.update("DELETE FROM photo_photo");
        List<String> ids = List.of(upload("plain.jpg", "image/jpeg"), upload("orient6-gps.jpg", "image/jpeg"),
                upload("orient8.jpg", "image/jpeg"), upload("gray.jpg", "image/jpeg"));
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Wohnzimmer"), cipher.encrypt(token)).getId();
        PageEntity page = targets.createPage(targetId, "Foto", List.of(new WidgetData(null, PhotoWidget.ID, 0, 0,
                12, 8, "{\"mode\":\"day\",\"showCaption\":false}")));
        TargetEntity target = targets.target(targetId);
        WidgetData widget = targets.widgets(page.getId()).getFirst();

        List<String> shown = new ArrayList<>();
        for (int day = 0; day < ids.size(); day++) {
            TestClock.set(TestClock.START.plus(Duration.ofDays(day)));
            kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow();
            shown.add(currentPhoto());
            List<String> before = rotationRows();
            assertThat(before).hasSize(1);
            // the layout editor's preview "at" the next days, the widget preview and the photo preview
            for (int ahead = 0; ahead < 4; ahead++) {
                Clock at = Clock.fixed(TestClock.START.plus(Duration.ofDays(day + ahead)), ZoneOffset.UTC);
                render.pagePng(targets.widgets(page.getId()), render.context(target, at),
                        TargetData.of(target).footer(), true);
                render.widgetPng(widget, render.context(target, at), TargetData.of(target).footer());
            }
            assertThat(resource.preview(ids.get(0), "6", "4", targetId, null, null, null, null, null, null, null,
                    null, null, null).getStatus()).isEqualTo(200);
            assertThat(rotationRows()).as("rotation after previews on day %d", day).isEqualTo(before);
        }
        // the Kindle still shows every photo once in the round
        assertThat(shown).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(ids);
        TestClock.reset();
    }
}
