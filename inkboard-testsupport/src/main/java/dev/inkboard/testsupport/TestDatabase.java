package dev.inkboard.testsupport;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import javax.sql.DataSource;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * An isolated PostgreSQL database of the test server ({@link TestPostgres}).
 *
 * @param name     database name
 * @param jdbcUrl  JDBC URL incl. the production session options ({@link TestPostgres#SESSION_OPTIONS})
 * @param user     user name
 * @param password password
 */
public record TestDatabase(String name, String jdbcUrl, String user, String password) {

    /** The JDBC URL without the session options, as an operator would configure {@code INKBOARD_DB_URL}. */
    public String plainJdbcUrl() {
        int query = jdbcUrl.indexOf('?');
        return query < 0 ? jdbcUrl : jdbcUrl.substring(0, query);
    }

    /** The JDBC URL with the options of the maintenance pool ({@code jdbc/inkboardNonJta}: Flyway, backup). */
    public String maintenanceJdbcUrl() {
        return TestPostgres.withProfile(plainJdbcUrl(), true);
    }

    /** A plain (non-pooled) DataSource, for unit tests without a container. */
    public DataSource dataSource() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(jdbcUrl);
        dataSource.setUser(user);
        dataSource.setPassword(password);
        return dataSource;
    }

    /**
     * OpenEJB configuration of Inkboard's two container DataSources under their production names, declared the
     * standard OpenEJB way ({@code new://Resource?type=javax.sql.DataSource}):
     * {@code jdbc/inkboard} (JTA) and {@code jdbc/inkboardNonJta} (not JTA, Flyway), plus
     * {@code openejb.log.factory=log4j2}.
     */
    public Properties openEjbProperties() {
        return openEjbProperties(0);
    }

    /** As {@link #openEjbProperties()}, with a larger pool ({@code maxActive > 0}) for concurrency tests. */
    public Properties openEjbProperties(int maxActive) {
        Properties p = new Properties();
        for (String[] ds : new String[][] {{"jdbc/inkboard", "true", jdbcUrl},
                {"jdbc/inkboardNonJta", "false", maintenanceJdbcUrl()}}) {
            p.setProperty(ds[0], "new://Resource?type=javax.sql.DataSource");
            p.setProperty(ds[0] + ".JdbcDriver", "org.postgresql.Driver");
            p.setProperty(ds[0] + ".JdbcUrl", ds[2]);
            p.setProperty(ds[0] + ".UserName", user);
            p.setProperty(ds[0] + ".Password", password);
            p.setProperty(ds[0] + ".JtaManaged", ds[1]);
            if (maxActive > 0) {
                p.setProperty(ds[0] + ".MaxActive", Integer.toString(maxActive));
            }
        }
        p.setProperty("openejb.log.factory", "log4j2");
        return p;
    }

    /** Runs statements on a connection of its own (auto-commit), e.g. to create stub tables. */
    public void execute(String... statements) {
        try (Connection connection = dataSource().getConnection(); Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("SQL failed on " + name + ": " + e.getMessage(), e);
        }
    }
}
