package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M9 end-to-end check of the device data: every value that the status page, the target list, the battery widget and
 * the footer show about a device is sent by the <em>generated</em> fetch script (downloaded from the server, run on a
 * fake Kindle file system: sysfs battery and charging, {@code /proc/net/wireless}, {@code /etc/prettyversion.txt},
 * {@code /proc/usid}, {@code /proc/uptime}, the next-wakeup wrapper next to it), parsed, stored and displayed, through
 * every status: never seen, online, late, offline, battery low, script outdated (plus the previous fetch result and a
 * wrong token that never counts as a visit).
 *
 * <p>Clock control: the embedded server runs on the real clock, so "time passes" by moving the stored device times
 * (last seen, expected wake-up, battery samples) back in the database; OpenJPA's data cache is off, so the server
 * reads them as they are.
 *
 * <p>Same data in the battery widget and the footer: the image the script wrote is byte-identical to the server's
 * device preview of the page at the fetch instant (stored battery, charging and last seen), and a render at one fixed
 * instant changes both inside the battery widget and inside the footer band when the reported battery state changes.
 * (The failsafe class path has no Inkboard classes, so the comparison render is the server's.)
 */
class DeviceDataIT {

    private static final String SERVER_SCRIPT_VERSION = "2";

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String targetId;
    private static String token;
    private static JsonObject layout;
    private static String pageId;
    /** A fixed render instant for comparing two device states (only the battery data differs). */
    private static final Instant COMPARE_AT = Instant.parse("2027-01-15T10:00:00Z");

    @TempDir
    static Path dir;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = PersonsIT.loggedIn(server);
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").add("footerBattery", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        targetId = ApiClient.json(created).getString("id");
        token = ApiClient.json(created).getString("accessToken");
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Akku")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "core.battery").add("x", 0).add("y", 0).add("w", 6).add("h", 2)
                        .add("config", Json.createObjectBuilder().add("showPercent", true).add("showLastSeen", true))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        pageId = ApiClient.json(page).getString("id");
        layout = ApiClient.json(admin.get("/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout"));
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void everyDeviceValueTravelsFromTheGeneratedScriptToTheStatusPageThroughEveryState() throws Exception {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "needs /bin/sh");
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/curl")), "needs /usr/bin/curl");

        // ---- never seen: registered, nothing known
        JsonObject status = status();
        assertThat(status.getString("state")).isEqualTo("NEVER_SEEN");
        assertThat(flags(status)).isEmpty();
        for (String key : List.of("lastSeen", "expectedNext", "battery", "charging", "wifi", "firmware", "model",
                "modelName", "uptimeSeconds", "script", "scheduled", "lastResult")) {
            assertThat(status.isNull(key)).as(key).isTrue();
        }
        assertThat(status.getJsonArray("batteryHistory")).isEmpty();
        assertThat(status.getInt("scriptExpected")).isEqualTo(Integer.parseInt(SERVER_SCRIPT_VERSION));
        JsonObject card = card();
        assertThat(card.getJsonObject("status").getString("state")).isEqualTo("NEVER_SEEN");
        assertThat(card.getJsonObject("telemetry").values()).allMatch(value -> value == JsonValue.NULL);

        // ---- install the generated package on a fake Kindle
        Map<String, byte[]> zip = unzip(admin.getBytes("/api/admin/targets/" + targetId
                + "/kindle-dash/inkboard-kindle.zip?server=" + URLEncoder.encode(server.baseUrl(),
                        StandardCharsets.UTF_8)).body());
        Path dashboard = Files.createDirectories(dir.resolve("dashboard"));
        Path script = install(dashboard, zip);
        String generated = Files.readString(script);
        assertThat(generated).contains("INKBOARD_SCRIPT_VERSION='" + SERVER_SCRIPT_VERSION + "'");
        String env = new String(zip.get("inkboard-kindle/local/env.sh"), StandardCharsets.UTF_8);
        assertThat(env).contains("ABORT_WINDOW=3", "ABORT_WINDOW_LONG=60", "INKBOARD_RETRIES=2",
                "REFRESH_SCHEDULE='*/30 5-22 * * *'");
        Path root = dir.resolve("sysroot");
        device(root, 57, true, -60);

        // ---- first fetch: online, every value on the status page and in the target list
        Instant before = Instant.now();
        String output = run(script);
        Instant after = Instant.now();
        assertThat(output).doesNotContain(token);
        status = status();
        assertThat(status.getString("state")).isEqualTo("ONLINE");
        assertThat(flags(status)).isEmpty();
        Instant seen = Instant.parse(status.getString("lastSeen"));
        assertThat(seen).isBetween(before.minusMillis(1), after.plusMillis(1));
        assertThat(status.getInt("battery")).isEqualTo(57);
        assertThat(status.getBoolean("charging")).isTrue();
        assertThat(status.getInt("wifi")).isEqualTo(80);
        assertThat(status.getString("firmware")).isEqualTo("5.16.2.1.1");
        assertThat(status.getString("model")).isEqualTo("0G1");
        assertThat(status.getString("modelName")).isEqualTo("Kindle Paperwhite 3");
        assertThat(status.getJsonNumber("uptimeSeconds").longValue()).isEqualTo(93784L);
        assertThat(status.getInt("script")).isEqualTo(Integer.parseInt(SERVER_SCRIPT_VERSION));
        assertThat(status.getBoolean("scheduled")).as("the next-wakeup wrapper is installed").isTrue();
        assertThat(status.isNull("lastResult")).as("no previous fetch").isTrue();
        Instant expected = Instant.parse(status.getString("expectedNext"));
        assertThat(expected).isAfter(seen).isBefore(seen.plus(Duration.ofHours(7)));
        assertThat(status.getJsonArray("batteryHistory")).hasSize(1);
        assertThat(status.getJsonArray("batteryHistory").getJsonObject(0).getInt("level")).isEqualTo(57);
        assertThat(status.getJsonArray("batteryHistory").getJsonObject(0).getBoolean("charging")).isTrue();
        assertThat(status.getJsonObject("quietHours").getString("start")).isEqualTo("23:00");
        card = card();
        assertThat(card.getJsonObject("status").getString("state")).isEqualTo("ONLINE");
        assertThat(card.getString("lastSeen")).isEqualTo(status.getString("lastSeen"));
        assertThat(card.getInt("battery")).isEqualTo(57);
        JsonObject telemetry = card.getJsonObject("telemetry");
        assertThat(telemetry.getInt("battery")).isEqualTo(57);
        assertThat(telemetry.getBoolean("charging")).isTrue();
        assertThat(telemetry.getInt("wifi")).isEqualTo(80);
        assertThat(telemetry.getString("firmware")).isEqualTo("5.16.2.1.1");
        assertThat(telemetry.getString("model")).isEqualTo("0G1");
        assertThat(telemetry.getJsonNumber("uptimeSeconds").longValue()).isEqualTo(93784L);
        assertThat(telemetry.getInt("script")).isEqualTo(Integer.parseInt(SERVER_SCRIPT_VERSION));
        assertThat(telemetry.getBoolean("scheduled")).isTrue();
        // the wake schedule the device stored is the one the server plans with
        assertThat(Files.readString(dashboard.resolve("local/state/inkboard-schedule")).strip())
                .isEqualTo(card.getJsonObject("refreshPlan").getString("schedule"));
        // battery widget and footer: the reported values, nothing else
        BufferedImage charged = sameDataInWidgetAndFooter(dir.resolve("dash.png"), seen, null);

        // ---- late: the expected wake-up passed 5 minutes ago (more than the 120 s latency)
        travel(Duration.between(Instant.now(), expected).plusMinutes(5));
        status = status();
        assertThat(status.getString("state")).isEqualTo("LATE");
        assertThat(card().getJsonObject("status").getString("state")).isEqualTo("LATE");
        assertThat(status.getInt("battery")).as("the values stay").isEqualTo(57);

        // ---- offline: two more days without a fetch
        travel(Duration.ofDays(2));
        status = status();
        assertThat(status.getString("state")).isEqualTo("OFFLINE");
        assertThat(card().getJsonObject("status").getString("state")).isEqualTo("OFFLINE");

        // ---- a wrong token is no visit; the device remembers the failure for its next request
        Path wrong = dashboard.resolve("local/fetch-wrong-token.sh");
        Files.writeString(wrong, generated.replace("INKBOARD_TOKEN='" + token + "'", "INKBOARD_TOKEN='not-the-token'"));
        String lastSeenBefore = status.getString("lastSeen");
        assertThat(runExpectingFailure(wrong)).doesNotContain(token);
        assertThat(status().getString("lastSeen")).isEqualTo(lastSeenBefore);
        assertThat(status().getString("state")).isEqualTo("OFFLINE");

        // ---- battery low: online again, 15 % and not charging; the previous result arrives
        device(root, 15, false, -75);
        before = Instant.now();
        run(script);
        after = Instant.now();
        status = status();
        assertThat(status.getString("state")).isEqualTo("ONLINE");
        assertThat(flags(status)).containsExactly("BATTERY_LOW");
        assertThat(status.getInt("battery")).isEqualTo(15);
        assertThat(status.getBoolean("charging")).isFalse();
        assertThat(status.getInt("wifi")).isEqualTo(50);
        assertThat(status.getString("lastResult")).isEqualTo("http4xx");
        seen = Instant.parse(status.getString("lastSeen"));
        assertThat(seen).isBetween(before.minusMillis(1), after.plusMillis(1));
        assertThat(status.getJsonArray("batteryHistory")).as("a new sample, the old one moved back > 30 min").hasSize(2);
        JsonObject latest = status.getJsonArray("batteryHistory").getJsonObject(1);
        assertThat(latest.getInt("level")).isEqualTo(15);
        assertThat(latest.getBoolean("charging")).isFalse();
        assertThat(card().getJsonObject("status").getJsonArray("flags").getValuesAs(JsonString::getString))
                .containsExactly("BATTERY_LOW");
        sameDataInWidgetAndFooter(dir.resolve("dash.png"), seen, charged);

        // ---- script outdated: an older installed fetch script (version 1) reports itself
        Path old = dashboard.resolve("local/fetch-old.sh");
        Files.writeString(old, generated.replace("INKBOARD_SCRIPT_VERSION='" + SERVER_SCRIPT_VERSION + "'",
                "INKBOARD_SCRIPT_VERSION='1'"));
        run(old);
        status = status();
        assertThat(status.getString("state")).isEqualTo("ONLINE");
        assertThat(flags(status)).containsExactly("BATTERY_LOW", "SCRIPT_OUTDATED");
        assertThat(status.getInt("script")).isEqualTo(1);
        assertThat(status.getInt("scriptExpected")).isEqualTo(Integer.parseInt(SERVER_SCRIPT_VERSION));
        assertThat(status.getString("lastResult")).isEqualTo("ok");
        assertThat(card().getJsonObject("telemetry").getInt("script")).isEqualTo(1);

        // ---- the current script on a charging device: every flag clears
        device(root, 80, true, -50);
        run(script);
        status = status();
        assertThat(status.getString("state")).isEqualTo("ONLINE");
        assertThat(flags(status)).isEmpty();
        assertThat(status.getInt("battery")).isEqualTo(80);
        assertThat(status.getInt("wifi")).isEqualTo(100);
    }

    // ---- the fake Kindle ----------------------------------------------------------------------------------------

    private static Path install(Path dashboard, Map<String, byte[]> zip) throws IOException {
        Path local = Files.createDirectories(dashboard.resolve("local"));
        Path script = local.resolve("fetch-dashboard.sh");
        Files.write(script, zip.get("inkboard-kindle/local/fetch-dashboard.sh"));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        // the wrapper next to the script: the device reports sched=1 (it follows the server's schedule)
        Path wakeup = dashboard.resolve("next-wakeup");
        Files.write(wakeup, zip.get("inkboard-kindle/next-wakeup"));
        Files.setPosixFilePermissions(wakeup, PosixFilePermissions.fromString("rwx------"));
        return script;
    }

    /** The sysfs/procfs files the script reads (no lipc on the test machine, so the fallbacks are used). */
    private static void device(Path root, int battery, boolean charging, int dBm) throws IOException {
        write(root.resolve("sys/class/power_supply/battery/capacity"), battery + "\n");
        write(root.resolve("sys/class/power_supply/battery/status"), (charging ? "Charging" : "Discharging") + "\n");
        write(root.resolve("proc/net/wireless"), "Inter-| sta-|   Quality        |\n face | tus | link level noise |\n"
                + " wlan0: 0000   45.  " + dBm + ".  -256        0      0      0      0      0        0\n");
        write(root.resolve("etc/prettyversion.txt"), "Kindle 5.16.2.1.1 (4479530001)\n");
        write(root.resolve("proc/usid"), "G090G1ABCDEFGHIJ\n");
        write(root.resolve("proc/uptime"), "93784.12 180000.00\n");
    }

    private static Process start(Path script) throws IOException {
        ProcessBuilder builder = new ProcessBuilder("/bin/sh", script.toString(), dir.resolve("dash.png").toString())
                .redirectErrorStream(true).redirectOutput(dir.resolve("fetch.log").toFile());
        builder.environment().put("INKBOARD_SYSROOT", dir.resolve("sysroot").toString());
        builder.environment().put("INKBOARD_HTTP_CLIENT", "curl");
        builder.environment().put("INKBOARD_RETRIES", "1");
        builder.environment().put("INKBOARD_EXTRAS", "0");
        builder.environment().put("PATH", "/usr/bin:/bin:/usr/sbin:/sbin");
        return builder.start();
    }

    private static String run(Path script) throws Exception {
        Process process = start(script);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String output = Files.readString(dir.resolve("fetch.log"));
        assertThat(process.exitValue()).as(output).isZero();
        return output;
    }

    private static String runExpectingFailure(Path script) throws Exception {
        Process process = start(script);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String output = Files.readString(dir.resolve("fetch.log"));
        assertThat(process.exitValue()).as(output).isNotZero();
        return output;
    }

    /** "Time passes": the stored device times move back (the server reads them unchanged, no data cache). */
    private static void travel(Duration back) {
        long ms = back.toMillis();
        server.database().execute(
                "UPDATE core_target SET last_seen_ms = last_seen_ms - " + ms + ", expected_wake_ms = expected_wake_ms - "
                        + ms + " WHERE id = '" + targetId + "'",
                "UPDATE core_battery_sample SET sampled_ms = sampled_ms - " + ms + " WHERE target_id = '" + targetId
                        + "'");
    }

    // ---- battery widget and footer -------------------------------------------------------------------------------

    /**
     * The image the script wrote is the production render of the page with the stored device data at the fetch time
     * (the device preview of the same page at that instant, {@code view=device}, is byte-identical: the Kindle endpoint
     * renders at the instant it records as last seen), and the reported battery state is drawn in both the battery
     * widget and the footer: a render at one fixed instant {@link #COMPARE_AT} differs from the one of the previous
     * battery state inside the widget and inside the footer band (the footer text otherwise only depends on the
     * render time, which is the same).
     *
     * @return the render at {@link #COMPARE_AT} with the current data, for the next comparison
     */
    private static BufferedImage sameDataInWidgetAndFooter(Path png, Instant fetchedAt, BufferedImage previous)
            throws Exception {
        byte[] device = Files.readAllBytes(png);
        PngInfo info = PngInfo.of(device);
        assertThat(info.width()).isEqualTo(1072);
        assertThat(info.height()).isEqualTo(1448);
        assertThat(info.grays()).hasSizeLessThanOrEqualTo(16);
        assertThat(device).as("device image = server render with the stored device data at %s", fetchedAt)
                .isEqualTo(preview(fetchedAt));
        BufferedImage now = ImageIO.read(new ByteArrayInputStream(preview(COMPARE_AT)));
        if (previous != null) {
            JsonObject grid = layout.getJsonObject("grid");
            JsonObject content = grid.getJsonObject("content");
            int rows = grid.getInt("rows");
            // the widget at x 0, y 0, 6 x 2 cells (integer cell math of the grid); the footer band below the content
            Rectangle widget = new Rectangle(0, 0, Math.floorDiv(6 * content.getInt("width"), 12),
                    Math.floorDiv(2 * content.getInt("height"), rows));
            int footerHeight = grid.getJsonObject("footer").getInt("height");
            Rectangle footer = new Rectangle(0, 1448 - footerHeight, 1072, footerHeight);
            assertThat(differs(previous, now, widget)).as("the battery widget shows the new level").isTrue();
            assertThat(differs(previous, now, footer)).as("the footer shows the new level").isTrue();
        }
        return now;
    }

    private static byte[] preview(Instant at) throws Exception {
        HttpResponse<byte[]> response = admin.getBytes("/api/admin/targets/" + targetId + "/pages/" + pageId
                + "/preview.png?view=device&at=" + at);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private static boolean differs(BufferedImage a, BufferedImage b, Rectangle area) {
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                if (a.getRaster().getSample(x, y, 0) != b.getRaster().getSample(x, y, 0)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- API ----------------------------------------------------------------------------------------------------

    private static JsonObject status() throws Exception {
        return ApiClient.json(admin.get("/api/admin/status")).getJsonArray("targets").getValuesAs(JsonObject.class)
                .stream().filter(t -> t.getString("id").equals(targetId)).findFirst().orElseThrow();
    }

    private static JsonObject card() throws Exception {
        return ApiClient.json(admin.get("/api/admin/targets/" + targetId));
    }

    private static List<String> flags(JsonObject status) {
        return status.getJsonArray("flags").getValuesAs(JsonString::getString);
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

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
