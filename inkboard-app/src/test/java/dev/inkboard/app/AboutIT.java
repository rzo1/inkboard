package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The "Über" page of the admin UI end to end: version, modules and the bundled license texts
 * ({@code GET /api/admin/about}, {@code GET /api/admin/about/licenses/{id}}), admin session required.
 */
class AboutIT {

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
    void aboutNamesTheVersionTheModulesAndTheLicenseDocuments() throws Exception {
        HttpResponse<String> response = admin.get("/api/admin/about");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        JsonObject about = ApiClient.json(response);
        assertThat(about.getString("version")).isNotBlank().isNotEqualTo("unknown").doesNotContain("${");
        assertThat(about.getString("java")).isNotBlank();
        assertThat(about.getJsonArray("modules").getValuesAs(JsonString.class)).extracting(JsonString::getString)
                .contains("core", "calendar", "weather", "mealplan", "transit", "todo", "messages");
        assertThat(about.getJsonArray("licenses").getValuesAs(JsonString.class)).extracting(JsonString::getString)
                .containsExactly("license", "notice", "third-party");
    }

    @Test
    void theLicenseTextsArePlainUtf8Text() throws Exception {
        HttpResponse<String> thirdParty = admin.get("/api/admin/about/licenses/third-party");
        assertThat(thirdParty.statusCode()).isEqualTo(200);
        assertThat(thirdParty.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v)
                .startsWith("text/plain").containsIgnoringCase("charset=utf-8"));
        assertThat(thirdParty.body()).contains("TwelveMonkeys", "Bootstrap");
        assertThat(admin.get("/api/admin/about/licenses/license").body()).contains("Apache License");
        assertThat(admin.get("/api/admin/about/licenses/notice").statusCode()).isEqualTo(200);
        HttpResponse<String> unknown = admin.get("/api/admin/about/licenses/pom.xml");
        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(ApiClient.json(unknown).getString("code")).isEqualTo("not_found");
    }

    @Test
    void withoutASessionEverythingIsRefused() throws Exception {
        ApiClient anonymous = server.client();
        assertThat(anonymous.get("/api/admin/about").statusCode()).isEqualTo(401);
        assertThat(anonymous.get("/api/admin/about/licenses/third-party").statusCode()).isEqualTo(401);
    }
}
