package dev.inkboard.photo.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.photo.Fixtures;
import dev.inkboard.photo.component.PhotoComponentTestBase;
import dev.inkboard.photo.component.TestClock;
import dev.inkboard.photo.web.PhotoResource;
import dev.inkboard.photo.widget.PhotoWidget;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.ws.rs.core.Response;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Adversary: the widget's {@code album} is a SELECT whose options come from the database
 * ({@code PhotoService.albums()}). {@code ConfigSchema.resolve} replaces a SELECT value that is not among the options
 * by the default, and the default of {@code album} is {@code ""} = "all photos". So once the configured album has no
 * photo any more (last photo deleted, album renamed) - or whenever the option query fails in the render path - the
 * Kindle silently shows photos of every album instead of the "no matching photos" state. The core documents exactly
 * this trap for DB-backed options (ConfigField.resolved: "must match nothing instead of falling back to the default,
 * which usually means all").
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class AlbumFilterFallbackComponentTest extends PhotoComponentTestBase {

    @Inject
    private PhotoResource resource;

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    @Inject
    private Jdbc jdbc;

    private static JsonObject json(Response response) {
        try (JsonReader reader = Json.createReader(new StringReader((String) response.getEntity()))) {
            return reader.readObject();
        }
    }

    private String upload(String fixture, String album) {
        Response response = resource.upload(Fixtures.bytes(fixture), "image/jpeg", album, null);
        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(201);
        return json(response).getString("id");
    }

    @Test
    void aWidgetForAnAlbumWithoutPhotosDoesNotShowThePhotosOfOtherAlbums() {
        TestClock.reset();
        jdbc.update("DELETE FROM photo_photo");
        String holiday = upload("plain.jpg", "urlaub");
        String christmas = upload("orient6-gps.jpg", "weihnachten");
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        targets.createPage(targetId, "Foto", List.of(new WidgetData(null, PhotoWidget.ID, 0, 0, 12, 8,
                "{\"mode\":\"day\",\"album\":\"weihnachten\",\"showCaption\":false}")));

        // the album's only photo is deleted
        assertThat(resource.delete(christmas).getStatus()).isEqualTo(204);

        // reference: the other album's photo switched off -> nothing can match ("no matching photos")
        assertThat(resource.patch(holiday, "{\"enabled\":false}".getBytes(StandardCharsets.UTF_8)).getStatus())
                .isEqualTo(200);
        byte[] noMatch = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();
        assertThat(kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png())
                .as("precondition: the same state renders the same bytes").isEqualTo(noMatch);

        // switched on again: it is in album "urlaub", so the "weihnachten" widget must still show nothing
        assertThat(resource.patch(holiday, "{\"enabled\":true}".getBytes(StandardCharsets.UTF_8)).getStatus())
                .isEqualTo(200);
        byte[] shown = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();

        assertThat(shown).as("a photo of album 'urlaub' appears in a widget restricted to album 'weihnachten'")
                .isEqualTo(noMatch);
    }
}
