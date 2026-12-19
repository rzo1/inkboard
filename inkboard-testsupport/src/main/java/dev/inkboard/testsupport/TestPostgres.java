package dev.inkboard.testsupport;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One PostgreSQL server per test JVM and an isolated database per test class.
 *
 * <p>By default the server is a Testcontainers container of {@value #DEFAULT_IMAGE} (system property
 * {@code inkboard.test.postgres.image} overrides the image), started on first use and removed when the JVM
 * ends (Testcontainers' reaper removes it even if the JVM is killed). So {@code mvn verify} needs a running
 * Docker daemon.
 *
 * <p>Alternatively an existing server can be used: system property {@code inkboard.test.postgres.url}
 * (a JDBC URL of a database the user may connect to, e.g. {@code jdbc:postgresql://localhost:5432/postgres})
 * plus {@code inkboard.test.postgres.user} / {@code inkboard.test.postgres.password}; the user needs the
 * {@code CREATEDB} privilege. Then no container is started.
 *
 * <p>Every database gets the session defaults of production ({@link #SESSION_OPTIONS}): a bounded
 * {@code lock_timeout} and {@code statement_timeout}, so a test that blocks a writer sees the same SQL state
 * (55P03) as the server.
 */
public final class TestPostgres {

    /** The PostgreSQL major the server and {@code docker-compose.yml} use. */
    public static final String DEFAULT_IMAGE = "postgres:18-alpine";

    /**
     * The libpq {@code options} of the request pool ({@code jdbc/inkboard}). Must be equal to the production value
     * {@code dev.inkboard.core.db.DataSourceProperties.Profile.REQUESTS} (a core test compares the whole URLs).
     */
    public static final String SESSION_OPTIONS = "-c lock_timeout=5s -c statement_timeout=8s";

    /** pgJDBC parameters of the request pool (client-side deadlines), as in production. */
    public static final String REQUEST_PARAMETERS = "connectTimeout=5&loginTimeout=5&socketTimeout=10&tcpKeepAlive=true";

    /** libpq {@code options} of the maintenance pool ({@code jdbc/inkboardNonJta}: Flyway, backup). */
    public static final String MAINTENANCE_OPTIONS = "-c lock_timeout=60s -c statement_timeout=0";

    /** pgJDBC parameters of the maintenance pool. */
    public static final String MAINTENANCE_PARAMETERS =
            "connectTimeout=5&loginTimeout=10&socketTimeout=900&tcpKeepAlive=true";

    private static final Map<String, TestDatabase> DATABASES = new ConcurrentHashMap<>();

    private static Server server;

    private TestPostgres() {
    }

    /** The database of a test class: created on first use, the same one for every later call in this JVM. */
    public static TestDatabase database(Class<?> testClass) {
        return database(testClass.getName());
    }

    /**
     * The database for {@code key}: created (empty) on first use, the same one for every later call with the
     * same key in this JVM.
     */
    public static TestDatabase database(String key) {
        return DATABASES.computeIfAbsent(key, TestPostgres::create);
    }

    /** A new, empty database on every call (for tests that need two databases, e.g. restore checks). */
    public static TestDatabase freshDatabase(String hint) {
        return create(hint + "#" + System.nanoTime());
    }

    /** The container if this JVM started one (empty when an external server is used). */
    public static Optional<PostgreSQLContainer> container() {
        return Optional.ofNullable(server().container());
    }

    /** JDBC URL of {@code database} on the test server, with the production options of the request pool. */
    public static String jdbcUrl(String database) {
        Server s = server();
        return withProfile("jdbc:postgresql://" + s.host() + ":" + s.port() + "/" + database, false);
    }

    /** {@code plainUrl} plus the options and parameters of the request pool or, if {@code maintenance}, Flyway's. */
    public static String withProfile(String plainUrl, boolean maintenance) {
        String options = maintenance ? MAINTENANCE_OPTIONS : SESSION_OPTIONS;
        return plainUrl + "?options=" + URLEncoder.encode(options, StandardCharsets.UTF_8).replace("+", "%20")
                + "&" + (maintenance ? MAINTENANCE_PARAMETERS : REQUEST_PARAMETERS);
    }

    private static TestDatabase create(String key) {
        String name = databaseName(key);
        Server s = server();
        try (Connection admin = DriverManager.getConnection(s.adminUrl(), s.user(), s.password());
                Statement statement = admin.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)");
            statement.execute("CREATE DATABASE " + name);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot create test database " + name + ": " + e.getMessage(), e);
        }
        return new TestDatabase(name, jdbcUrl(name), s.user(), s.password());
    }

    /** {@code t_<simple name>_<hash>}: readable, unique per key, at most 63 characters, no quoting needed. */
    static String databaseName(String key) {
        String simple = key.substring(key.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_");
        if (simple.length() > 40) {
            simple = simple.substring(0, 40);
        }
        return "t_" + simple + "_" + String.format("%08x", key.hashCode());
    }

    private static synchronized Server server() {
        if (server == null) {
            server = start();
        }
        return server;
    }

    private static Server start() {
        String url = System.getProperty("inkboard.test.postgres.url");
        if (url != null && !url.isBlank()) {
            String rest = url.substring("jdbc:postgresql://".length());
            String hostPort = rest.substring(0, rest.indexOf('/'));
            String host = hostPort.contains(":") ? hostPort.substring(0, hostPort.lastIndexOf(':')) : hostPort;
            int port = hostPort.contains(":") ? Integer.parseInt(hostPort.substring(hostPort.lastIndexOf(':') + 1))
                    : 5432;
            return new Server(host, port, url, System.getProperty("inkboard.test.postgres.user", "postgres"),
                    System.getProperty("inkboard.test.postgres.password", ""), null);
        }
        PostgreSQLContainer container = new PostgreSQLContainer(DockerImageName
                .parse(System.getProperty("inkboard.test.postgres.image", DEFAULT_IMAGE))
                .asCompatibleSubstituteFor("postgres"))
                .withDatabaseName("postgres")
                .withUsername("inkboard_test")
                .withPassword("inkboard-test-secret-pw")
                // test speed only: nothing must survive the container
                .withTmpFs(Map.of("/var/lib/postgresql", "rw"))
                .withCommand("postgres", "-c", "fsync=off", "-c", "synchronous_commit=off", "-c",
                        "full_page_writes=off", "-c", "max_connections=300");
        container.start();
        Runtime.getRuntime().addShutdownHook(new Thread(container::stop, "test-postgres-stop"));
        return new Server(container.getHost(), container.getMappedPort(5432), container.getJdbcUrl(),
                container.getUsername(), container.getPassword(), container);
    }

    private record Server(String host, int port, String adminUrl, String user, String password,
            PostgreSQLContainer container) {
    }
}
