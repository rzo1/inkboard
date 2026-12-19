package dev.inkboard.app;

import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Runs the packaged WAR as ROOT on the Inkboard TomEE distribution (the TomEE MicroProfile zip plus
 * the container libraries, {@code conf/log4j2.xml} and {@code bin/setenv.sh} that the
 * tomee-maven-plugin adds; the same layout the container image gets) in its own JVM, started with
 * {@code bin/catalina.sh run}. Unlike {@link EmbeddedInkboard} this controls the process
 * environment, so environment variables and "system property not set" can be tested for real.
 *
 * <p>The distribution in {@code target/inkboard-tomee} is used read-only as {@code CATALINA_HOME};
 * every server gets its own {@code CATALINA_BASE} with a copy of {@code conf/} (random HTTP port,
 * shutdown port disabled).
 */
final class TomeeDistribution implements AutoCloseable {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private static final String STARTED_MARKER = "Server startup in";

    private final Process process;
    private final Path base;
    private final Path log;
    private final String baseUrl;
    /** Kills the server if the build JVM ends without {@link #close()} (Ctrl-C, killed build). */
    private final Thread shutdownHook;

    private TomeeDistribution(Process process, Path base, Path log, int port) {
        this.process = process;
        this.base = base;
        this.log = log;
        this.baseUrl = "http://localhost:" + port;
        this.shutdownHook = new Thread(process::destroyForcibly, "inkboard-it-kill-tomee");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
    }

    /**
     * Starts the server and waits until Tomcat answers on its HTTP port, which it does once startup
     * is finished (also when the deployment of the web application failed).
     *
     * @param environment  variables added to the server's environment; {@code INKBOARD_DATA_DIR} is
     *                     never inherited from the build
     * @param systemProperties additional {@code -Dkey=value} JVM arguments
     */
    static TomeeDistribution start(Map<String, String> environment, Map<String, String> systemProperties)
            throws Exception {
        return start(environment, systemProperties, true, false);
    }

    /** Starts the server with exactly the given environment variables, nothing inherited from the build. */
    static TomeeDistribution startWithEnvironmentOnly(Map<String, String> environment,
            Map<String, String> systemProperties) throws Exception {
        return start(environment, systemProperties, false, false);
    }

    /**
     * Starts a server whose start is expected to fail: Inkboard then ends the JVM (status 1), possibly before
     * the HTTP connector answers. Returns once the connector answers or the process has ended.
     */
    static TomeeDistribution startExpectingExit(Map<String, String> environment, Map<String, String> systemProperties,
            boolean inheritEnvironment) throws Exception {
        return start(environment, systemProperties, inheritEnvironment, true, null);
    }

    /** Like {@link #startExpectingExit}, but deploys {@code war} as ROOT instead of the Inkboard WAR. */
    static TomeeDistribution startWithWarExpectingExit(Path war, Map<String, String> environment) throws Exception {
        return start(environment, Map.of(), true, true, war);
    }

    private static TomeeDistribution start(Map<String, String> environment, Map<String, String> systemProperties,
            boolean inheritEnvironment, boolean exitExpected) throws Exception {
        return start(environment, systemProperties, inheritEnvironment, exitExpected, null);
    }

    private static TomeeDistribution start(Map<String, String> environment, Map<String, String> systemProperties,
            boolean inheritEnvironment, boolean exitExpected, Path rootWar) throws Exception {
        Path home = Path.of(requiredProperty("inkboard.it.tomee.home"));
        if (!Files.isRegularFile(home.resolve("bin/bootstrap.jar"))) {
            throw new IllegalStateException("Inkboard TomEE distribution not found in " + home
                    + " (built by tomee-maven-plugin \"build\" in pre-integration-test)");
        }
        Path war = rootWar != null ? rootWar : Path.of(requiredProperty("inkboard.it.war"));
        Path work = Files.createDirectories(Path.of(requiredProperty("inkboard.it.workdir")));
        Path base = Files.createTempDirectory(work, "catalina-base-");
        int port = freePort();

        copyDirectory(home.resolve("conf"), base.resolve("conf"));
        for (String dir : List.of("logs", "temp", "work", "webapps")) {
            Files.createDirectories(base.resolve(dir));
        }
        Files.copy(war, base.resolve("webapps/ROOT.war"), StandardCopyOption.REPLACE_EXISTING);
        Path serverXml = base.resolve("conf/server.xml");
        String config = Files.readString(serverXml, StandardCharsets.UTF_8);
        if (!config.contains("port=\"8080\"") || !config.contains("<Server port=\"8005\"")) {
            throw new IllegalStateException("Unexpected conf/server.xml in the TomEE distribution");
        }
        Files.writeString(serverXml, config
                .replace("port=\"8080\"", "port=\"" + port + "\"")
                .replace("<Server port=\"8005\"", "<Server port=\"-1\""), StandardCharsets.UTF_8);

        // Started exactly like the container image starts it: bin/catalina.sh run, which reads
        // bin/setenv.sh (Log4j2 as log manager, see src/main/tomee/bin/setenv.sh). "run" execs the
        // JVM, so the process handle below is the server itself.
        List<String> options = new ArrayList<>();
        // The container's own messages are localized (Tomcat ships fr/ja/ko/zh-CN translations) and
        // tests assert on some of them; a test may still override the locale.
        options.add("-Duser.language=en");
        options.add("-Duser.country=US");
        systemProperties.forEach((key, value) -> options.add("-D" + key + "=" + value));
        StringBuilder catalinaOpts = new StringBuilder();
        for (String option : options) {
            if (option.indexOf('\'') >= 0) {
                throw new IllegalArgumentException("Single quotes are not supported in JVM options: " + option);
            }
            // catalina.sh passes CATALINA_OPTS through "eval"
            catalinaOpts.append('\'').append(option).append("' ");
        }

        Path log = base.resolve("console.log");
        ProcessBuilder builder = new ProcessBuilder("/bin/sh", home.resolve("bin/catalina.sh").toString(), "run")
                .directory(base.toFile())
                .redirectErrorStream(true)
                // append mode: the access log valve opens /dev/stdout itself (O_APPEND); with a truncating
                // redirect the JVM's own writes on Linux would overwrite its lines (separate file offsets)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        String path = builder.environment().getOrDefault("PATH", "/usr/bin:/bin");
        if (!inheritEnvironment) {
            builder.environment().clear();
            builder.environment().put("PATH", path);
        }
        for (String name : List.of("INKBOARD_DATA_DIR", "INKBOARD_ADMIN_BOOTSTRAP_PASSWORD", "INKBOARD_DB_URL",
                "INKBOARD_DB_USER", "INKBOARD_DB_PASSWORD", "INKBOARD_DB_PASSWORD_FILE", "JAVA_TOOL_OPTIONS",
                "JDK_JAVA_OPTIONS", "JAVA_OPTS", "CATALINA_OPTS", "CATALINA_PID", "CLASSPATH", "LOGGING_MANAGER",
                "LOGGING_CONFIG", "JRE_HOME")) {
            builder.environment().remove(name);
        }
        builder.environment().put("JAVA_HOME", System.getProperty("java.home"));
        builder.environment().put("CATALINA_HOME", home.toString());
        builder.environment().put("CATALINA_BASE", base.toString());
        builder.environment().put("CATALINA_TMPDIR", base.resolve("temp").toString());
        builder.environment().put("CATALINA_OPTS", catalinaOpts.toString().trim());
        if (inheritEnvironment && !environment.containsKey("INKBOARD_DB_URL")) {
            // an own, empty database of the test PostgreSQL, configured like the container image does it
            TestDatabase database = TestPostgres.freshDatabase("dist");
            builder.environment().put("INKBOARD_DB_URL", database.plainJdbcUrl());
            builder.environment().put("INKBOARD_DB_USER", database.user());
            builder.environment().put("INKBOARD_DB_PASSWORD", database.password());
        }
        builder.environment().putAll(environment);

        TomeeDistribution server = new TomeeDistribution(builder.start(), base, log, port);
        try {
            server.awaitStartup(exitExpected);
        } catch (Exception | Error e) {
            server.close();
            throw e;
        }
        return server;
    }

    /**
     * Waits until the HTTP connector answers (any status). Tomcat starts its connectors after all
     * web applications were deployed or failed to deploy, so this is independent of the language of
     * the log. Afterwards the "Server startup" line, written a moment later, is given a short time
     * to appear when the log is in English; it is not required.
     */
    private void awaitStartup(boolean exitExpected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        while (!answers()) {
            if (!process.isAlive() && exitExpected) {
                return;
            }
            if (!process.isAlive()) {
                throw new IllegalStateException("TomEE exited with " + process.exitValue() + ":\n" + output());
            }
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("TomEE did not start within 120 s:\n" + output());
            }
            Thread.sleep(200);
        }
        long grace = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!output().contains(STARTED_MARKER) && System.nanoTime() < grace) {
            Thread.sleep(100);
        }
    }

    private boolean answers() throws InterruptedException {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/health/live"))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HTTP.send(request, HttpResponse.BodyHandlers.discarding());
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** {@code http://localhost:<port>} of this server. */
    String baseUrl() {
        return baseUrl;
    }

    /** {@code CATALINA_BASE} of this server (logs/, conf/, webapps/). */
    Path base() {
        return base;
    }

    /** Console output (stdout and stderr) of the server so far. */
    String output() throws IOException {
        return Files.isRegularFile(log) ? Files.readString(log, StandardCharsets.UTF_8) : "";
    }

    /** GET with extra request headers (name, value, ...), body as bytes (e.g. gzip). */
    HttpResponse<byte[]> getBytes(String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(20))
                .GET();
        if (headers.length > 0) {
            builder.headers(headers);
        }
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** Waits for the server JVM to end by itself; its exit status, or -1 if it is still running after the wait. */
    int waitForExit(long seconds) throws InterruptedException {
        return process.waitFor(seconds, TimeUnit.SECONDS) ? process.exitValue() : -1;
    }

    /** Stops the server like a container runtime does (SIGTERM, then waits for the JVM to end). */
    @Override
    public void close() throws InterruptedException {
        try {
            process.destroy();
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(30, TimeUnit.SECONDS);
            }
        } finally {
            if (!process.isAlive()) {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException e) {
                    // the JVM is already shutting down; the hook does its job
                }
            }
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void copyDirectory(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path source : (Iterable<Path>) paths::iterator) {
                Path target = to.resolve(from.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static String requiredProperty(String name) {
        String value = System.getProperty(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("System property '" + name + "' is not set (see failsafe configuration)");
        }
        return value;
    }
}
