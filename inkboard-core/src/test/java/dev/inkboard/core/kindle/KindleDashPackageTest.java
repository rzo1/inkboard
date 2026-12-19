package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.inkboard.core.web.ApiException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The server's kindle-dash renderer against the contract of {@code kindle/README.md} and its reference
 * implementation {@code kindle/test/tool.py}: byte-identical output, the same validation verdicts, a zip whose
 * layout {@code install.sh} accepts, scripts that parse with {@code sh -n}.
 */
class KindleDashPackageTest {

    /** The special token of kindle/test/tool.py (shell and URL metacharacters). */
    static final String SPECIAL_TOKEN = "a b&c=d'e%f+g/h?#ü\"$x`y\\z;*";

    private static final Path KINDLE = Paths.get("..", "kindle").toAbsolutePath().normalize();

    static KindleDashPackage.Values values(String token) {
        return new KindleDashPackage.Values("http://truenas.lan:8080", "3f0c-target_1", token, 1, 1072, 1448,
                "truenas.lan", "Europe/Berlin", "CET-1CEST,M3.5.0,M10.5.0/3", "*/30 * * * *",
                "30,33,36,39,42,45,48,51,54,57 6 * * 1-5;*/3 7 * * 1-5;0 8 * * 1-5;*/30 * * * *", 86_400);
    }

    @Test
    void fetchScriptCarriesUrlTargetSizeAndTheQuotedToken() {
        String script = KindleDashPackage.fetchScript(values(SPECIAL_TOKEN));
        assertThat(script).doesNotContainPattern("@@[A-Z0-9_]+@@")
                .contains("INKBOARD_SERVER='http://truenas.lan:8080'", "INKBOARD_TARGET='3f0c-target_1'",
                        "INKBOARD_SCRIPT_VERSION='1'", "INKBOARD_WIDTH='1072'", "INKBOARD_HEIGHT='1448'")
                .contains("INKBOARD_TOKEN='" + SPECIAL_TOKEN.replace("'", "'\\''") + "'");
    }

    @Test
    void envScriptCarriesZoneScheduleAndWifiHostButNoToken() {
        String env = KindleDashPackage.envScript(values("secret-token-value"));
        assertThat(env).doesNotContainPattern("@@[A-Z0-9_]+@@")
                .contains("WIFI_TEST_IP='truenas.lan'", "TIMEZONE='Europe/Berlin'",
                        "INKBOARD_TZ_POSIX='CET-1CEST,M3.5.0,M10.5.0/3'", "REFRESH_SCHEDULE='*/30 * * * *'",
                        "INKBOARD_SCHEDULE='30,33,36,39,42,45,48,51,54,57 6 * * 1-5;", "SLEEP_SCREEN_INTERVAL='86400'")
                .doesNotContain("secret-token-value");
    }

    @Test
    void refusedValuesNameTheKeyButNeverTheValue() {
        for (String bad : List.of("tok\nen", "tok\ren", "tok\0en", "")) {
            assertThatThrownBy(() -> KindleDashPackage.fetchScript(values(bad)))
                    .isInstanceOf(KindleDashPackage.InvalidValueException.class)
                    .hasMessageContaining("INKBOARD_TOKEN")
                    .satisfies(e -> {
                        if (!bad.isEmpty()) {
                            assertThat(e.getMessage()).doesNotContain(bad);
                        }
                    });
        }
        assertThatThrownBy(() -> KindleDashPackage.render("x='@@INKBOARD_TOKEN@@'", Map.of()))
                .hasMessageContaining("no value for INKBOARD_TOKEN");
        assertThatThrownBy(() -> KindleDashPackage.render("x", Map.of("INKBOARD_TOKEN", "t")))
                .hasMessageContaining("unused");
        assertThatThrownBy(() -> KindleDashPackage.render("x='@@FOO@@'", Map.of("FOO", "t")))
                .hasMessageContaining("unknown key FOO");
        assertThat(values("secret").toString()).doesNotContain("secret");
    }

    @Test
    void zipHasTheLayoutOfTheReadmeAndOnlyTheFetchScriptHoldsTheToken() throws IOException {
        byte[] zip = KindleDashPackage.zip(values("the-token-xyz"));
        Map<String, String> entries = unzip(zip);
        assertThat(entries.keySet()).containsExactly("inkboard-kindle/", "inkboard-kindle/local/",
                "inkboard-kindle/install.sh", "inkboard-kindle/uninstall.sh", "inkboard-kindle/next-wakeup",
                "inkboard-kindle/dash.sh", "inkboard-kindle/LICENSE.kindle-dash", "inkboard-kindle/INSTALL.txt",
                "inkboard-kindle/local/fetch-dashboard.sh", "inkboard-kindle/local/env.sh");
        entries.forEach((name, content) -> {
            if (name.endsWith("local/fetch-dashboard.sh")) {
                assertThat(content).contains("the-token-xyz");
            } else {
                assertThat(content).as(name).doesNotContain("the-token-xyz");
            }
        });
        assertThat(entries.get("inkboard-kindle/install.sh"))
                .isEqualTo(Files.readString(KINDLE.resolve("install.sh")));
        assertThat(entries.get("inkboard-kindle/next-wakeup"))
                .isEqualTo(Files.readString(KINDLE.resolve("next-wakeup")));
        assertThat(entries.get("inkboard-kindle/INSTALL.txt")).contains("KUAL", "kindlemodding.org", "install.sh");
        // deterministic: same values, same bytes
        assertThat(KindleDashPackage.zip(values("the-token-xyz"))).isEqualTo(zip);
    }

    @Test
    void renderedScriptsParseWithSh(@TempDir Path dir) throws Exception {
        assumeTrue(Files.isExecutable(Paths.get("/bin/sh")), "no /bin/sh");
        Path fetch = dir.resolve("fetch-dashboard.sh");
        Path env = dir.resolve("env.sh");
        Files.writeString(fetch, KindleDashPackage.fetchScript(values(SPECIAL_TOKEN)));
        Files.writeString(env, KindleDashPackage.envScript(values(SPECIAL_TOKEN)));
        assertThat(run(dir, "/bin/sh", "-n", fetch.toString())).isZero();
        assertThat(run(dir, "/bin/sh", "-n", env.toString())).isZero();
        // the token survives the shell's quoting exactly
        String printed = output(dir, "/bin/sh", "-c",
                "eval \"$(grep \"^INKBOARD_TOKEN=\" \"$0\")\"; printf %s \"$INKBOARD_TOKEN\"", fetch.toString());
        assertThat(printed).isEqualTo(SPECIAL_TOKEN);
    }

    @Test
    void theZipInstallsIntoAKindleDashDirectory(@TempDir Path dir) throws Exception {
        assumeTrue(Files.isExecutable(Paths.get("/bin/sh")), "no /bin/sh");
        Path unpacked = dir.resolve("us");
        Files.createDirectories(unpacked.resolve("inkboard-kindle/local"));
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(KindleDashPackage.zip(values("tok-123"))))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.isDirectory()) {
                    Files.write(unpacked.resolve(entry.getName()), zip.readAllBytes());
                }
            }
        }
        Path dash = dir.resolve("dashboard");
        Files.createDirectories(dash.resolve("local"));
        Files.writeString(dash.resolve("dash.sh"), "#!/bin/sh\n# stock kindle-dash\n");
        Files.writeString(dash.resolve("start.sh"), "#!/bin/sh\n");
        Files.writeString(dash.resolve("next-wakeup"), "stock-binary\n");
        assertThat(run(dir, "/bin/sh", unpacked.resolve("inkboard-kindle/install.sh").toString(), dash.toString()))
                .isZero();
        assertThat(Files.readString(dash.resolve("local/fetch-dashboard.sh"))).contains("INKBOARD_TOKEN='tok-123'");
        assertThat(Files.readString(dash.resolve("next-wakeup.bin"))).isEqualTo("stock-binary\n");
        assertThat(Files.readString(dash.resolve("next-wakeup"))).contains("INKBOARD-NEXT-WAKEUP-WRAPPER");
        assertThat(Files.isExecutable(dash.resolve("local/fetch-dashboard.sh"))).isTrue();
        if (!System.getProperty("os.name", "").toLowerCase().contains("win")) {
            // token-holding files readable by the owner only (best effort on the Kindle's vfat, see install.sh)
            assertThat(Files.getPosixFilePermissions(dash.resolve("local/fetch-dashboard.sh")).toString())
                    .doesNotContain("GROUP", "OTHERS");
            assertThat(Files.getPosixFilePermissions(dash.resolve("local/env.sh")).toString())
                    .doesNotContain("GROUP", "OTHERS");
        }
    }

    // ---- parity with kindle/test/tool.py ---------------------------------------------------------------------

    @Test
    void outputIsByteIdenticalToTheReferenceRenderer(@TempDir Path dir) throws Exception {
        assumeTrue(python(), "python3 not available");
        KindleDashPackage.Values values = values(SPECIAL_TOKEN);
        Path fetch = dir.resolve("fetch.sh");
        Path env = dir.resolve("env.sh");
        List<String> fetchCommand = new ArrayList<>(List.of("python3", "-I", KINDLE.resolve("test/tool.py").toString(),
                "render", KINDLE.resolve("fetch-dashboard.sh.tmpl").toString(), fetch.toString()));
        values.fetchValues().forEach((k, v) -> fetchCommand.add(k + "=" + v));
        assertThat(run(dir, fetchCommand.toArray(String[]::new))).isZero();
        List<String> envCommand = new ArrayList<>(List.of("python3", "-I", KINDLE.resolve("test/tool.py").toString(),
                "render", KINDLE.resolve("env.sh.tmpl").toString(), env.toString()));
        values.envValues().forEach((k, v) -> envCommand.add(k + "=" + v));
        assertThat(run(dir, envCommand.toArray(String[]::new))).isZero();
        assertThat(KindleDashPackage.fetchScript(values)).isEqualTo(Files.readString(fetch));
        assertThat(KindleDashPackage.envScript(values)).isEqualTo(Files.readString(env));
    }

    @Test
    void validatorsAgreeWithTheReference(@TempDir Path dir) throws Exception {
        assumeTrue(python(), "python3 not available");
        Map<String, List<String>> vectors = new LinkedHashMap<>();
        vectors.put("INKBOARD_SERVER_URL", List.of("http://a", "https://h.lan:8080", "http://[::1]:8080",
                "ftp://x", "http://a b", "http://a/p_~%-", "http://", "HTTP://a", "http://a:0", "http://a:1",
                "http://a:65535", "http://a:65536", "http://a:99999", "http://a:", "http://:80", "http://a:8:9",
                "http://a:080/x", "http://a:123456"));
        vectors.put("INKBOARD_TARGET_ID", List.of("a-b_C9", "a b", "", "ü"));
        vectors.put("INKBOARD_TOKEN", List.of("x", "", SPECIAL_TOKEN));
        vectors.put("INKBOARD_SCRIPT_VERSION", List.of("0", "1", "999999999", "1000000000", "-1", "01", "1.0", ""));
        vectors.put("INKBOARD_WIDTH", List.of("0", "1", "20000", "20001", "1072"));
        vectors.put("INKBOARD_WIFI_TEST_HOST", List.of("truenas", "192.168.1.2", "fe80::1", "a_b", "",
                "a".repeat(253), "a".repeat(254)));
        vectors.put("INKBOARD_TIMEZONE", List.of("Europe/Berlin", "Etc/GMT+1", "UTC", "/x", "x/", "a//b", "a/../b",
                "a".repeat(64), "a".repeat(65), "Europe/Ber lin"));
        vectors.put("INKBOARD_TZ_POSIX", List.of("CET-1CEST,M3.5.0,M10.5.0/3", "UTC0", "<+03>-3", "UTC", "1ABC",
                "abc", "a".repeat(64) + "1"));
        vectors.put("INKBOARD_FALLBACK_SCHEDULE", List.of("*/30 * * * *", "0 * * * *", "0 */2 * * *", "* * * * *",
                "0 0 * * *", "0 8-17 * * MON-FRI", "0 8-17/2 * * *", "60 * * * *", "* * * *", "* * * * * *",
                "0 0 0 * *", "0 0 * 13 *", "0 0 * * 7", "0 0 * * sun", "1,2,,3 * * * *", ",1 * * * *",
                "5-1 * * * *", " */5  * * * * ", "*/0 * * * *", "*/60 * * * *", "*/59 * * * *", "1-2-3 * * * *",
                "* * * * *", "0\t0 * * *"));
        vectors.put("INKBOARD_SCHEDULE", List.of("*/30 * * * *", "*/30 * * * *;", "*/30 * * * *;;",
                "0 6 * * 1-5;*/3 7 * * 1-5;0,30 * * * *", "x", "",
                String.join(";", java.util.Collections.nCopies(16, "0 * * * *")),
                String.join(";", java.util.Collections.nCopies(17, "0 * * * *"))));
        vectors.put("INKBOARD_SLEEP_SCREEN_INTERVAL", List.of("1", "86400", "31536000", "31536001", "0"));

        StringBuilder script = new StringBuilder("import sys, json\nsys.path.insert(0, sys.argv[1])\nimport tool\n"
                + "v = json.load(open(sys.argv[2], encoding='utf-8'))\n"
                + "print(json.dumps([[k, s, bool(tool.VALIDATORS[k](s))] for k, ss in v.items() for s in ss]))\n");
        Path py = dir.resolve("check.py");
        Files.writeString(py, script);
        Path json = dir.resolve("vectors.json");
        jakarta.json.JsonObjectBuilder builder = jakarta.json.Json.createObjectBuilder();
        vectors.forEach((k, list) -> builder.add(k, jakarta.json.Json.createArrayBuilder(list)));
        Files.writeString(json, builder.build().toString());
        String out = output(dir, "python3", "-I", py.toString(), KINDLE.resolve("test").toString(), json.toString());
        jakarta.json.JsonArray results = jakarta.json.Json.createReader(new java.io.StringReader(out)).readArray();
        assertThat(results).hasSize(vectors.values().stream().mapToInt(List::size).sum());
        for (jakarta.json.JsonValue value : results) {
            jakarta.json.JsonArray row = value.asJsonArray();
            String key = row.getString(0);
            String input = row.getString(1);
            assertThat(KindleDashPackage.VALIDATORS.get(key).test(input)).as(key + " <" + input + ">")
                    .isEqualTo(row.getBoolean(2));
        }
    }

    // ---- server URL ----------------------------------------------------------------------------------------

    @Test
    void serverUrlKeepsSchemeHostAndPortOnly() {
        URI base = URI.create("http://192.168.1.20:8080/api/");
        assertThat(KindleDashResource.serverUrl(null, base)).isEqualTo("http://192.168.1.20:8080");
        assertThat(KindleDashResource.serverUrl(" ", base)).isEqualTo("http://192.168.1.20:8080");
        assertThat(KindleDashResource.serverUrl("http://truenas:8080/", base)).isEqualTo("http://truenas:8080");
        assertThat(KindleDashResource.serverUrl("HTTP://Truenas.lan", base)).isEqualTo("http://Truenas.lan");
        for (String bad : List.of("ftp://x", "http://x/path", "http://x?q=1", "http://u:p@x", "http://[::1]:8080",
                "nonsense", "http://", "http://a b")) {
            assertThatThrownBy(() -> KindleDashResource.serverUrl(bad, base)).as(bad).isInstanceOf(ApiException.class);
        }
    }

    // ---- helpers -------------------------------------------------------------------------------------------

    private static Map<String, String> unzip(byte[] zip) throws IOException {
        return unzipBytes(zip);
    }

    private static Map<String, String> unzipBytes(byte[] zip) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    private static boolean python() {
        try {
            Process process = new ProcessBuilder("python3", "--version").redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            return process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    private static int run(Path dir, String... command) throws Exception {
        Process process = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        if (process.exitValue() != 0) {
            System.err.println(String.join(" ", command[0]) + ": " + out);
        }
        return process.exitValue();
    }

    private static String output(Path dir, String... command) throws Exception {
        Process process = new ProcessBuilder(command).directory(dir.toFile()).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        String err = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(err).isZero();
        return out;
    }
}
