package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M8 end to end: the kindle-dash package of a target (admin only, URL and token inside, the token only in the fetch
 * script, refused server URLs), and the rendered fetch script itself run against the server with a fake Kindle file
 * system: it fetches the PNG, and the telemetry it collects arrives on the status page.
 */
class KindleDashIT {

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String targetId;
    private static String token;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = PersonsIT.loggedIn(server);
        HttpResponse<String> created = admin.post("/api/admin/targets",
                Json.createObjectBuilder().add("name", "Flur").add("withDefaultPage", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject target = ApiClient.json(created);
        targetId = target.getString("id");
        token = target.getString("accessToken");
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    private static String path(String file, String serverUrl) {
        return "/api/admin/targets/" + targetId + "/kindle-dash/" + file
                + (serverUrl == null ? "" : "?server=" + URLEncoder.encode(serverUrl, StandardCharsets.UTF_8));
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    @Test
    void onlyTheAdminGetsThePackage() throws Exception {
        ApiClient anonymous = server.client();
        for (String file : new String[] {"inkboard-kindle.zip", "fetch-dashboard.sh", "env.sh"}) {
            assertThat(anonymous.get(path(file, null)).statusCode()).as(file).isEqualTo(401);
        }
        // the Kindle token is not a key to the package either
        assertThat(anonymous.get(path("fetch-dashboard.sh", null) + "?token=" + token).statusCode()).isEqualTo(401);
    }

    @Test
    void thePackageCarriesServerUrlAndTokenOnlyInTheFetchScript() throws Exception {
        HttpResponse<byte[]> response = admin.getBytes(path("inkboard-kindle.zip", "http://truenas.lan:8080"));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/zip"));
        assertThat(response.headers().firstValue("Content-Disposition")).hasValue(
                "attachment; filename=\"inkboard-kindle-" + targetId + ".zip\"");
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(
                value -> assertThat(value).contains("no-store"));

        Map<String, byte[]> entries = unzip(response.body());
        assertThat(entries.keySet()).contains("inkboard-kindle/install.sh", "inkboard-kindle/uninstall.sh",
                "inkboard-kindle/next-wakeup", "inkboard-kindle/dash.sh", "inkboard-kindle/LICENSE.kindle-dash",
                "inkboard-kindle/INSTALL.txt", "inkboard-kindle/local/fetch-dashboard.sh",
                "inkboard-kindle/local/env.sh");
        String fetch = new String(entries.get("inkboard-kindle/local/fetch-dashboard.sh"), StandardCharsets.UTF_8);
        assertThat(fetch).contains("INKBOARD_SERVER='http://truenas.lan:8080'", "INKBOARD_TARGET='" + targetId + "'",
                "INKBOARD_TOKEN='" + token + "'", "INKBOARD_WIDTH='1072'", "INKBOARD_HEIGHT='1448'")
                .doesNotContain("@@INKBOARD_");
        entries.forEach((name, bytes) -> {
            if (!name.endsWith("local/fetch-dashboard.sh")) {
                assertThat(new String(bytes, StandardCharsets.ISO_8859_1)).as(name).doesNotContain(token);
            }
        });
        String env = new String(entries.get("inkboard-kindle/local/env.sh"), StandardCharsets.UTF_8);
        assertThat(env).contains("Europe/Berlin").doesNotContain("@@INKBOARD_");

        // without ?server= the URL the admin used is taken
        String single = admin.get(path("fetch-dashboard.sh", null)).body();
        assertThat(single).contains("INKBOARD_SERVER='" + server.baseUrl() + "'");
    }

    @Test
    void aServerUrlWithPathCredentialsOrAnotherSchemeIsRefused() throws Exception {
        for (String bad : new String[] {"http://truenas:8080/inkboard", "ftp://truenas", "http://user:pw@truenas",
                "http://truenas/?x=1", "http://tru'enas"}) {
            HttpResponse<String> response = admin.get(path("fetch-dashboard.sh", bad));
            assertThat(response.statusCode()).as(bad).isEqualTo(400);
            assertThat(response.body()).as(bad).contains("validation_failed");
        }
        assertThat(admin.get("/api/admin/targets/no-such-target/kindle-dash/env.sh").statusCode()).isEqualTo(404);
    }

    /** The rendered script on a fake Kindle (sysfs/procfs files, no lipc): image fetched, telemetry stored. */
    @Test
    void theRenderedFetchScriptFetchesTheImageAndReportsTheTelemetry(@TempDir Path dir) throws Exception {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "needs /bin/sh");
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/curl")), "needs /usr/bin/curl");
        Map<String, byte[]> entries = unzip(admin.getBytes(path("inkboard-kindle.zip", server.baseUrl())).body());
        Path local = Files.createDirectories(dir.resolve("dashboard/local"));
        Path script = local.resolve("fetch-dashboard.sh");
        Files.write(script, entries.get("inkboard-kindle/local/fetch-dashboard.sh"));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));

        Path root = dir.resolve("sysroot");
        write(root.resolve("sys/class/power_supply/battery/capacity"), "57\n");
        write(root.resolve("sys/class/power_supply/battery/status"), "Charging\n");
        write(root.resolve("proc/net/wireless"), "Inter-| sta-|   Quality        |\n face | tus | link level noise |\n"
                + " wlan0: 0000   45.  -60.  -256        0      0      0      0      0        0\n");
        write(root.resolve("etc/prettyversion.txt"), "Kindle 5.16.2.1.1 (4479530001)\n");
        write(root.resolve("proc/usid"), "G090G1ABCDEFGHIJ\n");
        write(root.resolve("proc/uptime"), "93784.12 180000.00\n");

        Path png = dir.resolve("dash.png");
        Path log = dir.resolve("fetch.log");
        ProcessBuilder builder = new ProcessBuilder("/bin/sh", script.toString(), png.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("INKBOARD_SYSROOT", root.toString());
        builder.environment().put("INKBOARD_HTTP_CLIENT", "curl");
        builder.environment().put("INKBOARD_RETRIES", "1");
        builder.environment().put("INKBOARD_EXTRAS", "0");
        builder.environment().put("PATH", "/usr/bin:/bin:/usr/sbin:/sbin");
        Process process = builder.start();
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String output = Files.readString(log);
        assertThat(process.exitValue()).as(output).isZero();
        assertThat(output).doesNotContain(token);

        PngInfo info = PngInfo.of(Files.readAllBytes(png));
        assertThat(info.width()).isEqualTo(1072);
        assertThat(info.height()).isEqualTo(1448);

        JsonObject device = ApiClient.json(admin.get("/api/admin/status")).getJsonArray("targets")
                .getValuesAs(JsonObject.class).stream().filter(t -> t.getString("id").equals(targetId))
                .findFirst().orElseThrow();
        assertThat(device.getString("state")).isEqualTo("ONLINE");
        assertThat(device.getInt("battery")).isEqualTo(57);
        assertThat(device.getBoolean("charging")).isTrue();
        assertThat(device.getInt("wifi")).isEqualTo(80);
        assertThat(device.getString("firmware")).isEqualTo("5.16.2.1.1");
        assertThat(device.getString("model")).isEqualTo("0G1");
        assertThat(device.getString("modelName")).isEqualTo("Kindle Paperwhite 3");
        assertThat(device.getJsonNumber("uptimeSeconds").longValue()).isEqualTo(93784L);
        assertThat(device.getInt("script")).isEqualTo(device.getInt("scriptExpected"));
        assertThat(device.getJsonArray("flags").getValuesAs(jakarta.json.JsonString.class))
                .extracting(jakarta.json.JsonString::getString).doesNotContain("SCRIPT_OUTDATED");
        assertThat(device.getJsonArray("batteryHistory")).isNotEmpty();
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
