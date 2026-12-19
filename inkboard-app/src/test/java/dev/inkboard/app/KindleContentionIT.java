package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * M7 adversary round 4: while another writer holds the target row longer than the lock timeout (5 s), the Kindle
 * endpoint answers 503 with {@code Retry-After} (the fetch script retries 5xx; a 4xx is a permanent refusal for it),
 * the admin API keeps its 409 {@code conflict} without {@code current} ("busy, retry"). Afterwards both work.
 */
class KindleContentionIT {

    private static EmbeddedInkboard server;
    private static ApiClient admin;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = PersonsIT.loggedIn(server);
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void lockContentionIs503ForTheDeviceAnd409ForTheAdminApi() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets",
                Json.createObjectBuilder().add("name", "Flur (belegt)").add("withDefaultPage", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject target = ApiClient.json(created);
        String id = target.getString("id");
        String image = "/api/targets/" + id + "/image.png?battery=50&token="
                + URLEncoder.encode(target.getString("accessToken"), StandardCharsets.UTF_8);

        HttpResponse<byte[]> device;
        HttpResponse<String> settings;
        try (Connection holder = server.database().dataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM core_target WHERE id = ? FOR UPDATE")) {
                lock.setString(1, id);
                lock.executeQuery().close();
            }
            device = admin.getBytes(image);
            settings = admin.put("/api/admin/targets/" + id, Json.createObjectBuilder().add("name", "Flur").build());
            holder.rollback();
        }

        assertThat(device.statusCode()).as(new String(device.body(), StandardCharsets.UTF_8)).isEqualTo(503);
        assertThat(device.headers().firstValue("Retry-After")).isPresent();
        assertThat(new String(device.body(), StandardCharsets.UTF_8)).contains("database_busy");
        assertThat(settings.statusCode()).as(settings.body()).isEqualTo(409);
        assertThat(ApiClient.json(settings).getString("code")).isEqualTo("conflict");
        assertThat(ApiClient.json(settings).containsKey("current")).isFalse();

        assertThat(admin.getBytes(image).statusCode()).isEqualTo(200);
        assertThat(admin.put("/api/admin/targets/" + id, Json.createObjectBuilder().add("name", "Flur").build())
                .statusCode()).isEqualTo(200);
    }
}
