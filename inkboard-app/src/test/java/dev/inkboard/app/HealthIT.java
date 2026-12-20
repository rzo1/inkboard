package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * E2E: the packaged WAR on embedded TomEE MicroProfile, checked over HTTP and through what the
 * server logged (same JVM arguments and the same container {@code log4j2.xml} as the server).
 */
class HealthIT {

    /** Layout of the container log4j2.xml: ISO timestamp with offset, level, [thread], abbreviated logger. */
    static final String LOG4J2_LINE = "(?m)^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}(Z|[+-]\\d{2}:\\d{2}) ";

    private static EmbeddedInkboard server;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    /** The web app manifest goes out as application/manifest+json (web.xml mime-mapping; Tomcat has none for it). */
    @Test
    void theWebAppManifestHasItsContentType() throws Exception {
        assertThat(server.get("/pwa/manifest.webmanifest").statusCode()).as("one manifest only").isEqualTo(404);
        for (String path : List.of("/manifest.webmanifest")) {
            HttpResponse<String> response = server.get(path);
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type")).as(path)
                    .hasValueSatisfying(type -> assertThat(type).startsWith("application/manifest+json"));
        }
    }

    @Test
    void livenessIsUp() throws Exception {
        JsonObject health = getHealth("/health/live");

        assertThat(health.getString("status")).isEqualTo("UP");
        assertThat(checkNames(health)).containsExactly("inkboard");
    }

    @Test
    void readinessIsUpAndBackedByARealDatabaseCheck() throws Exception {
        JsonObject health = getHealth("/health/ready");

        assertThat(health.getString("status")).isEqualTo("UP");
        assertThat(checkNames(health)).containsExactly("database");
        JsonObject database = health.getJsonArray("checks").getJsonObject(0);
        assertThat(database.getString("status")).isEqualTo("UP");
        assertThat(database.getJsonObject("data").getBoolean("reachable")).isTrue();
        assertThat(database.getJsonObject("data").getBoolean("migrated")).isTrue();
    }

    @Test
    void overallHealthCombinesLivenessAndReadiness() throws Exception {
        JsonObject health = getHealth("/health");

        assertThat(health.getString("status")).isEqualTo("UP");
        // TomEE contributes checks of its own here (e.g. its startup check), so no exact match
        assertThat(checkNames(health)).contains("inkboard", "database");
    }

    @Test
    void healthStaysPublicWhileTheApiNeedsALogin() throws Exception {
        assertThat(server.get("/health/ready").statusCode()).isEqualTo(200);
        assertThat(server.get("/api/admin/targets").statusCode()).isEqualTo(401);
    }

    @Test
    void databaseIsTheConfiguredPostgresql() throws Exception {
        // the server migrated exactly the configured database, through the DataSource of WEB-INF/resources.xml
        assertThat(server.output()).contains("Database: PostgreSQL ");
        server.database().execute("SELECT 1 FROM core_admin", "SELECT 1 FROM flyway_schema_history_core");
        // the server's pool holds connections to it (the session options themselves: DataSourcePropertiesTest, JdbcTest)
        try (java.sql.Connection connection = server.database().dataSource().getConnection();
                java.sql.Statement statement = connection.createStatement();
                java.sql.ResultSet rows = statement.executeQuery("SELECT count(*) FROM pg_stat_activity"
                        + " WHERE datname = current_database() AND pid <> pg_backend_pid()")) {
            rows.next();
            assertThat(rows.getInt(1)).as("server connections").isPositive();
        }
        assertThat(server.dataDir()).isDirectory();
    }

    @Test
    void applicationContainerAndJulLinesAppearExactlyOnceInTheLog4j2Layout() {
        String output = server.output();

        // application (Log4j2 API), with the active implementation named in the message
        assertThat(count(output, LOG4J2_LINE + "INFO  \\[[^]]+] d\\.i\\.c\\.InkboardStartup - Inkboard starting "
                + "\\(logging via org\\.apache\\.logging\\.log4j\\.core\\.LoggerContext, Java [^)]+\\)$")).isEqualTo(1);
        // Tomcat (java.util.logging through log4j-jul's LogManager)
        assertThat(count(output, LOG4J2_LINE + "INFO  \\[[^]]+] o\\.a\\.c\\.c\\.StandardService - Starting service "
                + "\\[Tomcat]$")).isEqualTo(1);
        // OpenEJB/TomEE (openejb.log.factory=log4j2)
        assertThat(count(output, LOG4J2_LINE + "INFO  \\[[^]]+] OpenEJB - OpenEJB http://tomee\\.apache\\.org/$"))
                .isEqualTo(1);
    }

    @Test
    void noSecondLoggingSystemAndNoSlf4jProviderNoise() {
        String output = server.output();

        assertThat(output).doesNotContain("SLF4J(").doesNotContain("JULServiceProvider")
                .doesNotContain("slf4j-jdk14");
        // OpenJPA's own default logger would print "<millis>  <unit>  INFO   [thread] openjpa..."
        assertThat(output).doesNotContainPattern("(?m)^\\d+\\s+inkboard-core\\s+");
    }

    @Test
    void applicationCodeSeesTheSameDataDirectoryAsTheDataSource() {
        String dataDir = server.dataDir().toAbsolutePath().normalize().toString();

        assertThat(server.output()).contains("InkboardStartup - Data directory: " + dataDir + System.lineSeparator());
        assertThat(server.dataDir().resolve("secret.key")).isRegularFile();
    }

    @Test
    void generatedOpenApiDocumentIsNotPublished() throws Exception {
        assertThat(server.get("/openapi").statusCode()).isEqualTo(404);
        assertThat(server.get("/openapi/").statusCode()).isEqualTo(404);
        assertThat(server.get("/api?_wadl").statusCode()).isIn(401, 404);
        // CXF's generated description of any resource: 404 everywhere, also without a session
        for (String path : List.of("/api/admin/targets?_wadl", "/api/admin/session?_wadl", "/health?_wadl",
                "/api/targets/x/image.png?_WADL&_type=json")) {
            HttpResponse<String> wadl = server.get(path);
            assertThat(wadl.statusCode()).as(path).isEqualTo(404);
            assertThat(wadl.body()).as(path).doesNotContain("<resource").doesNotContain("<application");
        }
    }

    @Test
    void requestBodiesWithoutASessionAreSmall() throws Exception {
        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
        java.net.URI login = java.net.URI.create(server.baseUrl() + "/api/admin/login");
        String big = "{\"password\":\"" + "x".repeat(9 * 1024) + "\"}";
        HttpResponse<String> tooLarge = client.send(java.net.http.HttpRequest.newBuilder(login)
                .header("Content-Type", "application/json").header("X-CSRF-Token", "1")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(big)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(tooLarge.statusCode()).isEqualTo(413);
        assertThat(tooLarge.body()).contains("8192");
        // a chunked body (no Content-Length) is cut off at the same limit
        HttpResponse<String> chunked = client.send(java.net.http.HttpRequest.newBuilder(login)
                .header("Content-Type", "application/json").header("X-CSRF-Token", "1")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofInputStream(
                        () -> new java.io.ByteArrayInputStream(big.getBytes(java.nio.charset.StandardCharsets.UTF_8))))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(chunked.statusCode()).isEqualTo(413);
        // the Kindle image request has no body at all
        HttpResponse<String> kindle = client.send(java.net.http.HttpRequest.newBuilder(
                java.net.URI.create(server.baseUrl() + "/api/targets/x/image.png?token=y"))
                .method("GET", java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(kindle.statusCode()).isEqualTo(413);
    }

    @Test
    void aStalledOrTricklingBodyEndsAfterTheDeadlineWithAJsonError() throws Exception {
        URI base = URI.create(server.baseUrl());
        for (boolean trickle : new boolean[] {false, true}) {
            try (java.net.Socket socket = new java.net.Socket(base.getHost(), base.getPort())) {
                long start = System.nanoTime();
                java.io.OutputStream out = socket.getOutputStream();
                out.write(("POST /api/admin/login HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                        + "X-CSRF-Token: x\r\nContent-Length: 1000\r\n\r\n{").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                socket.setSoTimeout(trickle ? 2_000 : 30_000);
                java.io.InputStream in = socket.getInputStream();
                int first = -1;
                while (first == -1) {
                    try {
                        first = in.read();
                    } catch (java.net.SocketTimeoutException e) {
                        out.write('x'); // trickle: one byte every 2 s
                        out.flush();
                    }
                    assertThat(System.nanoTime() - start).as("no answer after 20 s").isLessThan(20_000_000_000L);
                }
                java.io.ByteArrayOutputStream received = new java.io.ByteArrayOutputStream();
                received.write(first);
                socket.setSoTimeout(5_000);
                String answer = "";
                while (!complete(answer)) {
                    int next = in.read();
                    if (next == -1) {
                        break;
                    }
                    received.write(next);
                    answer = received.toString(StandardCharsets.UTF_8);
                }
                double seconds = (System.nanoTime() - start) / 1e9;
                assertThat(answer).as("trickle=%s", trickle).startsWith("HTTP/1.1 408").contains("\"code\":\"timeout\"");
                assertThat(seconds).as("trickle=%s: one overall deadline of 10 s", trickle).isBetween(9.5, 12.5);
            }
        }
    }

    /** Headers plus a body of the announced Content-Length. */
    private static boolean complete(String answer) {
        int end = answer.indexOf("\r\n\r\n");
        Matcher length = Pattern.compile("(?im)^content-length: *(\\d+)").matcher(answer);
        return end >= 0 && length.find()
                && answer.getBytes(StandardCharsets.UTF_8).length - end - 4 >= Integer.parseInt(length.group(1));
    }

    @Test
    void anAuthenticatedLargeBodyIsStillAccepted() throws Exception {
        ApiClient client = server.client();
        assertThat(client.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(200);
        // 20 KiB: above the anonymous limit, so it needs a buffering permit; the API answers, not the guard
        HttpResponse<String> response = client.post("/api/admin/password", Json.createObjectBuilder()
                .add("currentPassword", "wrong").add("newPassword", "y".repeat(20 * 1024)).build());
        assertThat(response.statusCode()).as(response.body()).isNotIn(408, 413, 503);
    }

    @Test
    void migrationsOfAllModulesRanAtStartupAndAllModulesAreRegistered() {
        String output = server.output();

        assertThat(output).contains("Module 'core': 8 migration(s) applied from db/migration/core, schema version 8");
        assertThat(output).contains(
                "Module 'calendar': 1 migration(s) applied from db/migration/calendar, schema version 1");
        assertThat(output).contains(
                "Module 'mealplan': 1 migration(s) applied from db/migration/mealplan, schema version 1");
        assertThat(output).contains(
                "Module 'messages': 2 migration(s) applied from db/migration/messages, schema version 2");
        assertThat(output).contains(
                "Module 'photo': 2 migration(s) applied from db/migration/photo, schema version 2");
        assertThat(output).contains("Module 'todo': 1 migration(s) applied from db/migration/todo, schema version 1");
        assertThat(output).contains(
                "Module 'transit': 3 migration(s) applied from db/migration/transit, schema version 3");
        assertThat(output).contains(
                "Module 'waste': 1 migration(s) applied from db/migration/waste, schema version 1");
        assertThat(output).contains(
                "Module 'weather': 2 migration(s) applied from db/migration/weather, schema version 2");
        assertThat(output).contains("Module 'wifi': 2 migration(s) applied from db/migration/wifi, schema version 2");
        assertThat(output).contains(
                "Modules: [core, calendar, mealplan, messages, photo, todo, transit, waste, weather, wifi]; widget types: "
                + "[calendar.agenda, calendar.today, calendar.week, core.battery, core.clock, core.text, "
                + "mealplan.week, messages.message, photo.daily, todo.list, transit.departures, waste.next, "
                + "weather.current, weather.forecast, weather.hourly, weather.sunmoon, weather.warnings, wifi.qr]");
    }

    @Test
    void thePwaShellIsServedWithSecurityHeaders() throws Exception {
        HttpResponse<String> index = server.get("/");

        assertThat(index.statusCode()).isEqualTo(200);
        // the entry module with its content version (StaticCacheIT checks the versioning)
        assertThat(index.body()).containsPattern("<script type=\"module\" src=\"/ui/app.js\\?v=[A-Za-z0-9_-]{12}\"></script>");
        assertThat(index.headers().firstValue("Content-Security-Policy").orElse("")).contains("default-src 'self'");
        assertThat(index.headers().firstValue("X-Frame-Options")).contains("DENY");
        for (String path : List.of("/ui/app.js", "/ui/theme-init.js", "/ui/tokens.css", "/ui/theme.css", "/ui/shell.css",
                "/ui/components.css", "/ui/chrome.css", "/ui/core/router.js", "/ui/core/i18n.js", "/ui/components/index.js",
                "/ui/sections/index.js", "/ui/sections/meals.js", "/ui/sections/todos.js", "/ui/sections/devices.js",
                "/ui/messages/common.de.json", "/ui/messages/common.en.json", "/ui/index.html", "/ui/redirect.js",
                "/lib/api.js", "/lib/i18n.js", "/pwa/install.js", "/pwa/service-worker.js", "/pwa/sw-routes.js",
                "/messages/rich-editor.js", "/messages/rich-model.js", "/messages/schedule.js", "/messages/warnings.js",
                "/messages/addressees.js", "/vendor/bootstrap/css/bootstrap.min.css", "/vendor/bootstrap-icons/sprite.svg",
                "/manifest.webmanifest", "/sw.js", "/icons/icon.svg", "/icons/apple-touch-icon.png", "/icons/icon-192.png",
                "/icons/icon-512.png", "/editor/", "/editor/editor.js")) {
            assertThat(server.get(path).statusCode()).as(path).isEqualTo(200);
        }
        // the old admin app is gone
        for (String path : List.of("/js/app.js", "/css/app.css", "/i18n/de.json", "/messages/messages-view.js")) {
            assertThat(server.get(path).statusCode()).as(path).isEqualTo(404);
        }
        assertThat(server.get("/ui/messages/common.de.json").body()).contains("\"auth.login.title\": \"Anmelden\"");
        assertThat(server.get("/ui/messages/common.en.json").body()).contains("\"auth.login.title\": \"Sign in\"");
    }

    static int count(String output, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(output);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static JsonObject getHealth(String path) throws Exception {
        HttpResponse<String> response = server.get(path);
        assertThat(response.statusCode()).as("GET %s -> %s", path, response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        try (JsonReader reader = Json.createReader(new StringReader(response.body()))) {
            return reader.readObject();
        }
    }

    private static List<String> checkNames(JsonObject health) {
        return health.getJsonArray("checks").stream()
                .map(check -> check.asJsonObject().getString("name"))
                .toList();
    }
}
