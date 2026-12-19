package dev.inkboard.core.db;

/**
 * Properties provider of {@code jdbc/inkboardNonJta} (Flyway migrations, backup): the same database and
 * credentials as {@link DataSourceProperties}, with the {@link Profile#MAINTENANCE} profile (no statement timeout,
 * a long socket timeout).
 */
public class NonJtaDataSourceProperties extends DataSourceProperties {

    @Override
    protected Profile profile() {
        return Profile.MAINTENANCE;
    }
}
