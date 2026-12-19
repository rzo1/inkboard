package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Adversary M2 round 1, end to end. MINOR findings, opt-in with {@code -Dinkboard.adversary.minor=true}.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class M2Round1AdversaryIT {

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

    /**
     * The "distinct marker" rule is checked by reading all persons and then inserting, without any lock
     * or unique constraint: persons created at the same time (double tap, two phones) all get the
     * same suggested marker. Observed against tomee:run: 8 parallel POSTs gave 4 persons with
     * {tone 0, solid}. The same race lets the person count exceed {@code MAX_PERSONS}.
     */
    @Test
    @Order(1)
    void parallelCreatesNeverProduceIndistinguishableMarkers() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                String name = "Parallel " + i;
                Callable<HttpResponse<String>> call = () -> admin.post("/api/admin/persons",
                        Json.createObjectBuilder().add("name", name).build());
                futures.add(pool.submit(call));
            }
            for (Future<HttpResponse<String>> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdown();
        }
        Set<String> markers = new HashSet<>();
        List<String> duplicates = new ArrayList<>();
        for (JsonValue value : PersonsIT.array(admin.get("/api/admin/persons"))) {
            String marker = value.asJsonObject().getJsonObject("marker").toString();
            if (!markers.add(marker)) {
                duplicates.add(value.asJsonObject().getString("name") + " " + marker);
            }
        }
        assertThat(duplicates).as("persons sharing one marker").isEmpty();
    }

    /**
     * MAX_PERSONS is 30, but there are only 18 pairwise distinct markers (6 solid tones 3 apart, 4
     * pattern tones <= 10 for each of 3 styles). From the 19th person on, every create is refused
     * with a marker error, whatever marker is chosen: the advertised limit is unreachable.
     */
    @Test
    @Order(2)
    void theAdvertisedPersonLimitIsReachable() throws Exception {
        for (JsonValue value : PersonsIT.array(admin.get("/api/admin/persons"))) {
            admin.delete("/api/admin/persons/" + value.asJsonObject().getString("id"));
        }
        int created = 0;
        for (int i = 0; i < 30; i++) {
            HttpResponse<String> response = admin.post("/api/admin/persons",
                    Json.createObjectBuilder().add("name", "Person " + i).build());
            if (response.statusCode() == 201) {
                created++;
            } else {
                JsonObject error = ApiClient.json(response);
                assertThat(error.getString("code")).as(response.body()).isEqualTo("limit_reached");
                break;
            }
        }
        assertThat(created).isEqualTo(30);
    }
}
