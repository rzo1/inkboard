package dev.inkboard.core.db;

import dev.inkboard.core.config.DataDir;
import dev.inkboard.core.config.DataDirException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.apache.logging.log4j.LogManager;

/**
 * TomEE "properties-provider" of the DataSource resource {@code jdbc/inkboard} in {@code WEB-INF/resources.xml}
 * ({@code jdbc/inkboardNonJta} uses the subclass {@link NonJtaDataSourceProperties}): TomEE instantiates this
 * class while it configures the resource and adds what {@link #provides()} returns to the properties written in
 * the XML.
 *
 * <p>It contributes what depends on the environment: {@code JdbcUrl}, {@code UserName} and {@code Password}
 * of the PostgreSQL database ({@link DatabaseConfig}: {@code INKBOARD_DB_URL}, {@code INKBOARD_DB_USER},
 * {@code INKBOARD_DB_PASSWORD} or {@code INKBOARD_DB_PASSWORD_FILE}). The URL gets the pool's {@link Profile}:
 * session settings ({@code lock_timeout}, {@code statement_timeout}; PostgreSQL waits for a lock forever by
 * default, but the services expect a blocked writer to fail with 55P03, answered with 409) and client-side
 * deadlines of the driver (connect, login, socket), so a database that stops answering never hangs a thread.
 *
 * <p>It also checks the data directory ({@link DataDir}) first: the application cannot work without it
 * (secret key file, caches), and this provider is the earliest hook of the deployment, so an unusable
 * directory aborts the deployment with one clear line instead of failing later.
 */
public class DataSourceProperties {

    /**
     * What a pool's connections get on top of the configured URL: PostgreSQL session settings (libpq
     * {@code options}) and pgJDBC client-side deadlines (seconds). The client-side deadlines matter when the
     * server does not answer at all (frozen, paused, network partition): {@code statement_timeout} is enforced by
     * the server and then never fires.
     *
     * @param options    libpq {@code options}: {@code -c name=value ...}
     * @param parameters pgJDBC URL parameters, in this order
     */
    public record Profile(String options, Map<String, String> parameters) {

        /**
         * {@code jdbc/inkboard} (requests, rendering, background refreshes). {@code lock_timeout} 5 s: a blocked
         * writer fails with 55P03 (409 for the client) instead of hanging a request thread;
         * {@code statement_timeout} 8 s, below the {@code socketTimeout} of 10 s, so a slow statement ends with
         * 57014 on the server before the client gives up; connect and login 5 s each. Together with the pool's
         * borrow validation ({@code isValid(3)}, see {@code resources.xml}) a request against a frozen server
         * ends after about 10 s while a pool connection is free, after up to about 20 s when more concurrent
         * requests than the pool size (8) wait for a connection; both inside the Kindle script's 25 s deadline
         * (measured with a paused database container).
         */
        public static final Profile REQUESTS = new Profile("-c lock_timeout=5s -c statement_timeout=8s",
                parameters("connectTimeout", "5", "loginTimeout", "5", "socketTimeout", "10", "tcpKeepAlive", "true"));

        /**
         * {@code jdbc/inkboardNonJta} (Flyway migrations at startup, the backup export). No
         * {@code statement_timeout} (a migration may rewrite a large table; the backup sets its own, 10 min, per
         * transaction), {@code lock_timeout} 60 s, {@code socketTimeout} 15 min as the last resort against a
         * frozen server.
         */
        public static final Profile MAINTENANCE = new Profile("-c lock_timeout=60s -c statement_timeout=0",
                parameters("connectTimeout", "5", "loginTimeout", "10", "socketTimeout", "900", "tcpKeepAlive", "true"));

        private static Map<String, String> parameters(String... pairs) {
            Map<String, String> map = new LinkedHashMap<>();
            for (int i = 0; i + 1 < pairs.length; i += 2) {
                map.put(pairs[i], pairs[i + 1]);
            }
            return Collections.unmodifiableMap(map);
        }
    }

    /** The libpq options of {@link Profile#REQUESTS} (the session defaults the services rely on). */
    public static final String SESSION_OPTIONS = Profile.REQUESTS.options();

    /** The profile of the pool this provider serves; {@link NonJtaDataSourceProperties} overrides it. */
    protected Profile profile() {
        return Profile.REQUESTS;
    }

    /**
     * Called by TomEE through reflection.
     *
     * @throws DataDirException if the data directory cannot be used
     * @throws DatabaseConfigException if the database settings cannot be used; both abort the deployment
     *         with a message that names the setting
     */
    public Properties provides() {
        Properties properties = new Properties();
        try {
            DataDir.requireUsable(DataDir.resolve());
            DatabaseConfig config = DatabaseConfig.resolve();
            properties.setProperty("JdbcUrl", jdbcUrl(config.url(), profile()));
            properties.setProperty("UserName", config.user());
            properties.setProperty("Password", config.password());
        } catch (DataDirException | DatabaseConfigException e) {
            // TomEE reports the exception only as a "Caused by" deep inside its deployment stack
            // traces. One plain line first.
            LogManager.getLogger(DataSourceProperties.class).error("Inkboard cannot start: {}", e.getMessage());
            // a failed deployment would leave Tomcat up with nothing deployed (404 forever)
            dev.inkboard.core.StartupFailure.exitSoon();
            throw e;
        }
        return properties;
    }

    /** {@link #jdbcUrl(String, Profile)} with {@link Profile#REQUESTS}. */
    static String jdbcUrl(String configured) {
        return jdbcUrl(configured, Profile.REQUESTS);
    }

    /**
     * The configured URL plus the profile's {@code options} and parameters. What the administrator already set in
     * the URL wins ({@code options} as a whole, every other parameter by name).
     */
    public static String jdbcUrl(String configured, Profile profile) {
        int query = configured.indexOf('?');
        Set<String> present = new HashSet<>();
        if (query >= 0) {
            for (String parameter : configured.substring(query + 1).split("&")) {
                int equals = parameter.indexOf('=');
                present.add(equals < 0 ? parameter : parameter.substring(0, equals));
            }
        }
        StringBuilder url = new StringBuilder(configured);
        String separator = query < 0 ? "?" : configured.endsWith("?") || configured.endsWith("&") ? "" : "&";
        if (!present.contains("options")) {
            url.append(separator).append("options=")
                    .append(URLEncoder.encode(profile.options(), StandardCharsets.UTF_8).replace("+", "%20"));
            separator = "&";
        }
        for (Map.Entry<String, String> parameter : profile.parameters().entrySet()) {
            if (!present.contains(parameter.getKey())) {
                url.append(separator).append(parameter.getKey()).append('=').append(parameter.getValue());
                separator = "&";
            }
        }
        return url.toString();
    }

    /** The URL without its query (which may carry credentials), for log lines. */
    public static String forLog(String url) {
        int query = url.indexOf('?');
        return query < 0 ? url : url.substring(0, query);
    }
}
