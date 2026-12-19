package dev.inkboard.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import org.apache.tomee.embedded.Configuration;
import org.apache.tomee.embedded.Container;

/**
 * Runs the packaged WAR in an embedded TomEE (full MicroProfile stack on the test classpath),
 * deployed as the ROOT context on a random port, with its data directory below {@code target/}.
 *
 * <p>Everything the server prints to stdout while it runs is also captured, so tests can check
 * what was logged through the server's Log4j2 configuration ({@code src/main/tomee/conf/log4j2.xml},
 * set by the failsafe configuration together with the JVM arguments of the server).
 *
 * <p>The database is an own PostgreSQL database of the shared test server ({@link TestPostgres}, one
 * container per test JVM), handed to the server through the same MicroProfile Config properties as
 * {@code INKBOARD_DB_URL/USER/PASSWORD} in production.
 *
 * <p>The admin bootstrap password is {@link #BOOTSTRAP_PASSWORD}.
 */
final class EmbeddedInkboard implements AutoCloseable {

    /** Bootstrap password of the admin account in the E2E tests. */
    static final String BOOTSTRAP_PASSWORD = "e2e-bootstrap-password";

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final Path dataDir;
    private final TestDatabase database;
    private final Container container;
    private final PrintStream originalOut;
    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
    private final String baseUrl;

    private EmbeddedInkboard(Path dataDir, TestDatabase database) throws Exception {
        this.dataDir = dataDir;
        this.database = database;
        File war = new File(requiredProperty("inkboard.it.war"));
        if (!war.isFile()) {
            throw new IllegalStateException("WAR not found: " + war + " (ITs run after the package phase)");
        }

        originalOut = System.out;
        System.setOut(new PrintStream(new Tee(originalOut, captured), true, StandardCharsets.UTF_8));
        try {
            // read through MicroProfile Config by the DataSource's properties provider and the application
            System.setProperty("inkboard.data.dir", dataDir.toAbsolutePath().toString());
            System.setProperty("inkboard.admin.bootstrap.password", BOOTSTRAP_PASSWORD);
            // plain URL: the DataSource adds the session options (lock and statement timeouts) itself
            System.setProperty("inkboard.db.url", database.plainJdbcUrl());
            System.setProperty("inkboard.db.user", database.user());
            System.setProperty("inkboard.db.password", database.password());

            Configuration configuration = new Configuration().randomHttpPort();
            configuration.setDir(Files.createTempDirectory(workDir(), "tomee-").toString());
            // same switch as conf/system.properties of the TomEE MicroProfile distribution
            configuration.property("tomee.mp.scan", "all");
            // the connector settings of conf/server.xml (tomee:run, distribution, image)
            configuration.property("connector.attributes.maxSwallowSize", "0");
            configuration.property("connector.attributes.connectionTimeout", "10000");
            configuration.property("connector.attributes.compression", "on");
            configuration.property("connector.attributes.compressibleMimeType", ServerXml.compressibleMimeTypes());

            container = new Container(configuration);
            container.deploy("", war, true);
            baseUrl = "http://localhost:" + configuration.getHttpPort();
        } catch (Exception | Error e) {
            System.setOut(originalOut);
            throw e;
        }
    }

    /** Starts a server on a fresh, empty data directory and a fresh, empty database. */
    static EmbeddedInkboard start() throws Exception {
        return start(Files.createTempDirectory(workDir(), "data-"), TestPostgres.freshDatabase("it"));
    }

    /** Starts a server on the given data directory and database (both may already contain data). */
    static EmbeddedInkboard start(Path dataDir, TestDatabase database) throws Exception {
        return new EmbeddedInkboard(dataDir, database);
    }

    Path dataDir() {
        return dataDir;
    }

    /** The server's database (for direct checks from the test, outside the server). */
    TestDatabase database() {
        return database;
    }

    String baseUrl() {
        return baseUrl;
    }

    /** A new client with its own cookies (a new "browser"). */
    ApiClient client() {
        return new ApiClient(baseUrl);
    }

    /** Everything written to stdout since the server was started. */
    String output() {
        System.out.flush();
        return captured.toString(StandardCharsets.UTF_8);
    }

    HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    @Override
    public void close() {
        try {
            container.close();
        } finally {
            System.setOut(originalOut);
        }
    }

    private static Path workDir() throws IOException {
        return Files.createDirectories(Path.of(requiredProperty("inkboard.it.workdir")));
    }

    private static String requiredProperty(String name) {
        String value = System.getProperty(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("System property '" + name + "' is not set (see failsafe configuration)");
        }
        return value;
    }

    private static final class Tee extends OutputStream {

        private final OutputStream first;
        private final OutputStream second;

        Tee(OutputStream first, OutputStream second) {
            this.first = first;
            this.second = second;
        }

        @Override
        public synchronized void write(int b) throws IOException {
            first.write(b);
            second.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) throws IOException {
            first.write(b, off, len);
            second.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {
            first.flush();
        }
    }
}
