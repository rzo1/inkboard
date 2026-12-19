package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * E2E on the Inkboard TomEE distribution (TomEE 11.0.0-M2 MicroProfile zip plus the container
 * libraries and configuration of {@code inkboard-app/src/main/tomee}) in its own process, started
 * with {@code bin/catalina.sh run}: what depends on the process environment (data directory from an
 * environment variable or the default), on the server's start script (Log4j2 as JUL log manager)
 * and on the distribution's endpoints and access log, none of which the embedded container of
 * {@link HealthIT} has.
 */
class DistributionIT {

    private static final String LOG4J2_PREFIX = "(?m)^\\d{4}-\\d{2}-\\d{2}T\\S+ INFO  \\[[^]]+] ";

    @Test
    void dataDirectoryComesFromTheEnvironmentVariableWhenNoSystemPropertyIsSet() throws Exception {
        Path dataDir = newDirectory("data-env-");

        try (TomeeDistribution server = TomeeDistribution.start(
                Map.of("INKBOARD_DATA_DIR", dataDir.toString()), Map.of())) {
            HttpResponse<String> ready = server.get("/health/ready");

            assertThat(ready.statusCode()).as(server.output()).isEqualTo(200);
            assertThat(ready.body()).contains("\"status\":\"UP\"", "\"name\":\"database\"", "\"migrated\":true");
            assertThat(server.get("/health/live").statusCode()).isEqualTo(200);
            // static files on the real distribution (WAR unpacked like webapps/ROOT in the image): always
            // revalidated, strong content ETag, no 1980 Last-Modified (StaticCacheIT has the details)
            HttpResponse<String> app = server.get("/js/app.js");
            assertThat(app.statusCode()).isEqualTo(200);
            assertThat(app.headers().firstValue("Cache-Control")).hasValue("no-cache");
            assertThat(app.headers().firstValue("Last-Modified")).isEmpty();
            assertThat(app.headers().firstValue("ETag")).hasValueSatisfying(etag -> assertThat(etag).matches("\"[A-Za-z0-9_-]{43}\""));
            // conf/server.xml compresses text files for gzip clients; the content ETag then goes out weak
            HttpResponse<byte[]> zipped = server.getBytes("/ui/app.js", "Accept-Encoding", "gzip");
            assertThat(zipped.statusCode()).isEqualTo(200);
            assertThat(zipped.headers().firstValue("Content-Encoding")).hasValue("gzip");
            assertThat(zipped.headers().firstValue("ETag")).hasValueSatisfying(etag -> assertThat(etag).matches("W/\"[A-Za-z0-9_-]{43}\""));
            assertThat(zipped.headers().allValues("Vary").toString().toLowerCase(java.util.Locale.ROOT)).contains("accept-encoding");
            try (var in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(zipped.body()))) {
                assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).contains("createRouter");
            }
            assertThat(server.getBytes("/icons/icon-192.png", "Accept-Encoding", "gzip").headers().firstValue("Content-Encoding")).isEmpty();
            assertThat(server.output()).containsPattern(
                    LOG4J2_PREFIX + "d\\.i\\.c\\.InkboardStartup - Data directory: " + Pattern.quote(dataDir.toString()) + "$");
            // the database comes from INKBOARD_DB_* (the session options are not logged)
            assertThat(server.output()).containsPattern(
                    LOG4J2_PREFIX + "d\\.i\\.c\\.InkboardStartup - Database: PostgreSQL \\S+.* at "
                            + "jdbc:postgresql://[^?\\s]+ as inkboard_test$");
            // lib/inkboard-resolver.jar on the JVM class path via bin/setenv.sh: the startup self-check passed
            assertThat(server.output()).containsPattern(LOG4J2_PREFIX
                    + "d\\.i\\.c\\.n\\.OutboundGuard - Outbound resolver guard active: ").doesNotContain(
                    "Outbound resolver guard NOT active");
        }
    }

    @Test
    void theDatabasePasswordCanComeFromAFileLikeADockerSecret() throws Exception {
        TestDatabase database = TestPostgres.freshDatabase("pwfile");
        Path secret = Files.writeString(newDirectory("secret-").resolve("db_password"), database.password() + "\n");

        try (TomeeDistribution server = TomeeDistribution.start(Map.of(
                "INKBOARD_DATA_DIR", newDirectory("data-pwfile-").toString(),
                "INKBOARD_DB_URL", database.plainJdbcUrl(),
                "INKBOARD_DB_USER", database.user(),
                "INKBOARD_DB_PASSWORD_FILE", secret.toString()), Map.of())) {
            assertThat(server.get("/health/ready").statusCode()).as(server.output()).isEqualTo(200);
            assertThat(server.output()).doesNotContain(database.password());
        }
        // the migrations ran in exactly this database (fails if the table is missing)
        database.execute("SELECT 1 FROM core_admin");
    }

    /**
     * A password file the server's user cannot read (the compose secret keeps the host file's owner and mode): one
     * ERROR line with the setting, the path, the process UID and the file's owner/mode, never the content; then
     * the JVM exits so the restart policy (and the log) make it visible.
     */
    @Test
    void anUnreadablePasswordFileNamesPathAndUidAndEndsTheJvm() throws Exception {
        String password = "content-of-an-unreadable-secret";
        Path secret = Files.writeString(newDirectory("secret-unreadable-").resolve("db_password"), password);
        Files.setPosixFilePermissions(secret, java.util.Set.of());
        assumeTrue(!Files.isReadable(secret), "the build runs as root: every file is readable");
        try (TomeeDistribution server = TomeeDistribution.startExpectingExit(Map.of(
                "INKBOARD_DATA_DIR", newDirectory("data-unreadable-").toString(),
                "INKBOARD_DB_URL", "jdbc:postgresql://127.0.0.1:1/inkboard",
                "INKBOARD_DB_PASSWORD_FILE", secret.toString()), Map.of(), true)) {
            assertThat(server.waitForExit(60)).as(server.output()).isEqualTo(1);
            assertThat(server.output())
                    .contains("Inkboard cannot start: The database password file (INKBOARD_DB_PASSWORD_FILE = '"
                            + secret + "') cannot be read: AccessDeniedException (permission denied)")
                    .containsPattern("process uid=\\d+ gid=\\d+; file owner uid=\\d+ gid=\\d+ mode=---------")
                    .contains("chown 568:568")
                    .doesNotContain(password);
        } finally {
            Files.setPosixFilePermissions(secret, java.util.Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE));
        }
    }

    @Test
    void anUnreachableDatabaseKeepsReadinessDownWithoutLeakingThePassword() throws Exception {
        String password = "never-log-this-password";
        try (TomeeDistribution server = TomeeDistribution.start(Map.of(
                "INKBOARD_DATA_DIR", newDirectory("data-nodb-").toString(),
                // nothing listens on port 1
                "INKBOARD_DB_URL", "jdbc:postgresql://127.0.0.1:1/inkboard?connectTimeout=2",
                "INKBOARD_DB_USER", "inkboard",
                "INKBOARD_DB_PASSWORD", password), Map.of())) {
            assertThat(server.get("/health/ready").statusCode()).as(server.output()).isNotEqualTo(200);
            // M8 adversary r1: repeated probes (the Docker healthcheck) log the DOWN state once, not per probe,
            // and TomEE's ERROR "Reporting DOWN status" line is filtered (conf/log4j2.xml)
            for (int i = 0; i < 3; i++) {
                assertThat(server.get("/health/ready").statusCode()).isNotEqualTo(200);
            }
            String output = server.output();
            assertThat(output).doesNotContain("Reporting DOWN status");
            assertThat(output.split("Readiness DOWN: ", -1)).as(output).hasSize(2);
            assertThat(output).doesNotContain(password).doesNotContain("Inkboard started");
        }
    }

    /**
     * While Inkboard waits for its database, readiness is 503 (the application is deployed, not a 404 zombie)
     * and the API answers 503 {@code starting}; when the wait is over, the JVM exits with status 1, so the
     * container's restart policy takes over.
     */
    @Test
    void whenTheDatabaseNeverComesUpReadinessIs503AndTheJvmExitsNonZero() throws Exception {
        String password = "never-log-this-password-either";
        try (TomeeDistribution server = TomeeDistribution.start(Map.of(
                "INKBOARD_DATA_DIR", newDirectory("data-nodb-exit-").toString(),
                "INKBOARD_DB_URL", "jdbc:postgresql://127.0.0.1:1/inkboard",
                "INKBOARD_DB_USER", "inkboard",
                "INKBOARD_DB_PASSWORD", password,
                "INKBOARD_DB_STARTUP_TIMEOUT", "15"), Map.of())) {
            HttpResponse<String> ready = server.get("/health/ready");
            assertThat(ready.statusCode()).as(server.output()).isEqualTo(503);
            assertThat(ready.body()).contains("\"migrated\":false");
            HttpResponse<String> api = server.get("/api/admin/session");
            assertThat(api.statusCode()).isEqualTo(503);
            assertThat(api.body()).contains("\"code\":\"starting\"");

            assertThat(server.waitForExit(90)).as(server.output()).isEqualTo(1);
            assertThat(server.output())
                    .contains("Database not reachable at startup")
                    .contains("Inkboard cannot start: database still not reachable after 15 s")
                    .doesNotContain(password)
                    .doesNotContain("Inkboard started");
        }
    }

    @Test
    void systemPropertyWinsOverTheEnvironmentVariable() throws Exception {
        Path fromEnvironment = newDirectory("data-env-");
        Path fromProperty = newDirectory("data-prop-");

        try (TomeeDistribution server = TomeeDistribution.start(
                Map.of("INKBOARD_DATA_DIR", fromEnvironment.toString()),
                Map.of("inkboard.data.dir", fromProperty.toString()))) {
            assertThat(server.get("/health/ready").statusCode()).as(server.output()).isEqualTo(200);
            assertThat(server.output()).contains("Data directory: " + fromProperty)
                    .doesNotContain("Data directory: " + fromEnvironment);
        }
        assertThat(fromEnvironment).isEmptyDirectory();
    }

    @Test
    void anEmptySystemPropertyDoesNotHideTheEnvironmentVariable() throws Exception {
        Path dataDir = newDirectory("data-blank-prop-");

        try (TomeeDistribution server = TomeeDistribution.start(
                Map.of("INKBOARD_DATA_DIR", dataDir.toString()), Map.of("inkboard.data.dir", ""))) {
            assertThat(server.get("/health/ready").statusCode()).as(server.output()).isEqualTo(200);
            assertThat(server.output()).contains("Data directory: " + dataDir);
        }
    }

    @Test
    void withNeitherPropertyNorVariableTheDefaultSlashDataIsUsed() throws Exception {
        // Success with /data is covered by the container image (M6). Here: a machine where /data
        // does not exist and cannot be created, so the start must fail and name /data and the setting.
        Path defaultDir = Path.of("/data");
        assumeTrue(!Files.exists(defaultDir) && !Files.isWritable(defaultDir.getParent()),
                "/data exists or could be created by this build");

        try (TomeeDistribution server = TomeeDistribution.startExpectingExit(Map.of(), Map.of(), false)) {
            // no Tomcat left running with nothing deployed: the JVM ends, the restart policy takes over
            assertThat(server.waitForExit(60)).as(server.output()).isEqualTo(1);
            assertThat(server.output())
                    .contains("Inkboard cannot start: Inkboard data directory '/data' cannot be created")
                    .contains("Set the environment variable INKBOARD_DATA_DIR (or the system property "
                            + "inkboard.data.dir)")
                    .contains("Exiting with status 1")
                    .doesNotContain("Inkboard started");
        }
        assertThat(defaultDir).doesNotExist();
    }

    @Test
    void unusableDataDirectoryFailsTheDeploymentWithAMessageThatNamesTheSetting() throws Exception {
        // a path below a regular file can never be created, whoever runs the build
        Path file = Files.createTempFile(workDir(), "not-a-directory-", ".txt");
        Path dataDir = file.resolve("data");

        try (TomeeDistribution server = TomeeDistribution.startExpectingExit(
                Map.of("INKBOARD_DATA_DIR", dataDir.toString()), Map.of(), true)) {
            // Tomcat does not keep running without the application: the JVM ends with status 1
            assertThat(server.waitForExit(60)).as(server.output()).isEqualTo(1);
            String output = server.output();

            assertThat(output)
                    .containsPattern("(?m)^\\S+ ERROR \\[main] d\\.i\\.c\\.d\\.DataSourceProperties - "
                            + "Inkboard cannot start: Inkboard data directory '" + Pattern.quote(dataDir.toString())
                            + "' cannot be created")
                    .contains("Set the environment variable INKBOARD_DATA_DIR (or the system property "
                            + "inkboard.data.dir)")
                    .doesNotContain("inkboard.data.dir/")
                    .contains("Exiting with status 1")
                    .doesNotContain("Inkboard started");
        }
    }

    /**
     * M8, the zombie gap of M6c: the ROOT application fails before any Inkboard code runs (here a malformed
     * {@code web.xml}). Without the container-level start guard Tomcat keeps running and answers 404 forever; with
     * it the JVM ends with status 1 and the container's restart policy applies.
     */
    @Test
    void whenTheRootApplicationFailsBeforeInkboardRunsTheStartGuardEndsTheJvm() throws Exception {
        Path war = newDirectory("broken-war-").resolve("ROOT.war");
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(war))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("WEB-INF/web.xml"));
            zip.write("<web-app><this is not xml".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try (TomeeDistribution server = TomeeDistribution.startWithWarExpectingExit(war,
                Map.of("INKBOARD_DATA_DIR", newDirectory("data-broken-war-").toString()))) {
            assertThat(server.waitForExit(60)).as(server.output()).isEqualTo(1);
            assertThat(server.output())
                    .containsPattern("ERROR \\[[^]]+] d\\.i\\.t\\.ApplicationStartGuard - Inkboard: the web application "
                            + "ROOT (failed to start|is not deployed); the server would only answer 404\\. Exiting with "
                            + "status 1")
                    .doesNotContain("Inkboard started");
        }
    }

    @Test
    void containerJulOpenEjbAndApplicationLogThroughLog4j2ExactlyOnce() throws Exception {
        String output;
        try (TomeeDistribution server = TomeeDistribution.start(
                Map.of("INKBOARD_DATA_DIR", newDirectory("data-logging-").toString()), Map.of())) {
            assertThat(server.get("/health/ready").statusCode()).as(server.output()).isEqualTo(200);
            output = server.output();
        }
        String stopped = output;

        // application (Log4j2 API)
        assertThat(HealthIT.count(stopped, LOG4J2_PREFIX + "d\\.i\\.c\\.InkboardStartup - Inkboard starting "
                + "\\(logging via org\\.apache\\.logging\\.log4j\\.core\\.LoggerContext, Java [^)]+\\)$")).isEqualTo(1);
        // Tomcat through java.util.logging (log4j-jul LogManager instead of JULI)
        assertThat(HealthIT.count(stopped, LOG4J2_PREFIX + "o\\.a\\.c\\.s\\.Catalina - Server startup in "))
                .isEqualTo(1);
        // OpenEJB/TomEE (openejb.log.factory=log4j2)
        assertThat(HealthIT.count(stopped, LOG4J2_PREFIX + "OpenEJB - OpenEJB http://tomee\\.apache\\.org/$"))
                .isEqualTo(1);
        // nothing in JULI's format (dd-MMM-yyyy), no second SLF4J provider, no OpenJPA default logger
        assertThat(stopped).doesNotContainPattern("(?m)^\\d{2}-\\S{3,4}-\\d{4} ")
                .doesNotContain("SLF4J(").doesNotContain("JULServiceProvider")
                .doesNotContainPattern("(?m)^\\d+\\s+inkboard-core\\s+");
    }

    @Test
    void theAccessLogGoesToTheConsoleWithoutTheQueryStringWithTheKindleToken() throws Exception {
        Path base;
        String output;
        try (TomeeDistribution server = TomeeDistribution.start(
                Map.of("INKBOARD_DATA_DIR", newDirectory("data-access-log-").toString()), Map.of())) {
            assertThat(server.get("/api/targets/00000000-0000-4000-8000-000000000000/image.png"
                    + "?token=SECRET-TOKEN-VALUE&battery=50").statusCode()).as(server.output()).isEqualTo(401);
            base = server.base();
            output = server.output();
        }
        // on standard output (docker logs), unbuffered, so the line is there before the server stops
        assertThat(output)
                .containsPattern("(?m)^access \\S+ - - \\[[^\\]]+\\] "
                        + "\"GET /api/targets/00000000-0000-4000-8000-000000000000/image\\.png HTTP/1\\.1\" 401 ")
                .doesNotContain("SECRET-TOKEN-VALUE");
        assertThat(output.lines().filter(line -> line.startsWith("access "))).noneMatch(line -> line.contains("token="));
        // no access log files that would pile up in the logs/ tmpfs of the container
        try (var files = Files.list(base.resolve("logs"))) {
            assertThat(files.map(f -> f.getFileName().toString())).noneMatch(name -> name.contains("access"));
        } catch (java.nio.file.NoSuchFileException noLogsDirectory) {
            // nothing written there at all
        }
    }

    @Test
    void containerEndpointsAreNotExposed() throws Exception {
        try (TomeeDistribution server = TomeeDistribution.start(
                Map.of("INKBOARD_DATA_DIR", newDirectory("data-endpoints-").toString()), Map.of())) {
            assertThat(server.get("/health/ready").statusCode()).as(server.output()).isEqualTo(200);

            assertThat(server.get("/openapi").statusCode()).isEqualTo(404);
            assertThat(server.get("/openapi/").statusCode()).isEqualTo(404);
            assertThat(server.get("/openapi?format=json").statusCode()).isEqualTo(404);
            assertThat(server.get("/tomee/ejb").statusCode()).isEqualTo(404);
            assertThat(server.get("/manager/html").statusCode()).isEqualTo(404);
        }
    }

    /**
     * The connector of conf/server.xml: a body the guard refused is not drained on a worker thread
     * (maxSwallowSize 0, the connection is closed), and container error pages are JSON without stack
     * traces.
     */
    @Test
    void refusedBodiesCloseTheConnectionAndContainerErrorsAreJson() throws Exception {
        try (TomeeDistribution server = TomeeDistribution.start(
                Map.of("INKBOARD_DATA_DIR", newDirectory("data-connector-").toString()), Map.of())) {
            assertThat(server.get("/health/ready").statusCode()).as(server.output()).isEqualTo(200);
            java.net.URI base = java.net.URI.create(server.baseUrl());
            try (java.net.Socket socket = new java.net.Socket(base.getHost(), base.getPort())) {
                java.io.OutputStream out = socket.getOutputStream();
                out.write(("POST /api/admin/targets HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                        + "X-CSRF-Token: x\r\nContent-Length: 100000\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                socket.setSoTimeout(5_000);
                java.io.InputStream in = socket.getInputStream();
                long start = System.nanoTime();
                String answer = new String(in.readAllBytes(), StandardCharsets.UTF_8); // until the server closes
                assertThat(answer).startsWith("HTTP/1.1 413").contains("\"code\":\"too_large\"");
                assertThat((System.nanoTime() - start) / 1e9).as("closed right after the answer").isLessThan(3.0);
            }
            try (java.net.Socket socket = new java.net.Socket(base.getHost(), base.getPort())) {
                socket.getOutputStream().write("GET /api/x%ZZ HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                socket.setSoTimeout(5_000);
                String answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertThat(answer).startsWith("HTTP/1.1 400").containsIgnoringCase("content-type: application/json")
                        .doesNotContain("<html").doesNotContain("org.apache").doesNotContain("Exception");
            }
        }
    }

    private static Path workDir() throws Exception {
        return Files.createDirectories(Path.of(System.getProperty("inkboard.it.workdir")));
    }

    private static Path newDirectory(String prefix) throws Exception {
        return Files.createTempDirectory(workDir(), prefix).toAbsolutePath();
    }
}
