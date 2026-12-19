package dev.inkboard.core.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.config.DataDir;
import dev.inkboard.core.config.DataDirException;
import dev.inkboard.testsupport.TestPostgres;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DataSourcePropertiesTest {

    private static final String[] PROPERTIES = {DataDir.PROPERTY, DatabaseConfig.URL, DatabaseConfig.USER,
            DatabaseConfig.PASSWORD, DatabaseConfig.PASSWORD_FILE};

    private final Map<String, String> previous = new HashMap<>();

    @BeforeEach
    void remember() {
        for (String name : PROPERTIES) {
            previous.put(name, System.getProperty(name));
            System.clearProperty(name);
        }
    }

    @AfterEach
    void restore() {
        previous.forEach((name, value) -> {
            if (value == null) {
                System.clearProperty(name);
            } else {
                System.setProperty(name, value);
            }
        });
    }

    @Test
    void theUrlGetsTheSessionTimeoutsAsLibpqOptions() {
        String deadlines = "&connectTimeout=5&loginTimeout=5&socketTimeout=10&tcpKeepAlive=true";
        assertThat(DataSourceProperties.jdbcUrl("jdbc:postgresql://db:5432/inkboard"))
                .isEqualTo("jdbc:postgresql://db:5432/inkboard?options=-c%20lock_timeout%3D5s%20-c%20statement_timeout%3D8s"
                        + deadlines);
        assertThat(DataSourceProperties.jdbcUrl("jdbc:postgresql://db/inkboard?sslmode=disable"))
                .isEqualTo("jdbc:postgresql://db/inkboard?sslmode=disable&options=-c%20lock_timeout%3D5s"
                        + "%20-c%20statement_timeout%3D8s" + deadlines);
        assertThat(DataSourceProperties.jdbcUrl("jdbc:postgresql://db/inkboard?options=-c%20lock_timeout%3D1s"
                + "&socketTimeout=99"))
                .as("own options and parameters of the administrator win")
                .isEqualTo("jdbc:postgresql://db/inkboard?options=-c%20lock_timeout%3D1s&socketTimeout=99"
                        + "&connectTimeout=5&loginTimeout=5&tcpKeepAlive=true");
        assertThat(DataSourceProperties.jdbcUrl("jdbc:postgresql://db/inkboard",
                DataSourceProperties.Profile.MAINTENANCE))
                .as("Flyway and the backup: no statement timeout, long socket timeout")
                .isEqualTo("jdbc:postgresql://db/inkboard?options=-c%20lock_timeout%3D60s%20-c%20statement_timeout%3D0"
                        + "&connectTimeout=5&loginTimeout=10&socketTimeout=900&tcpKeepAlive=true");
        assertThat(DataSourceProperties.forLog("jdbc:postgresql://db/inkboard?password=secret"))
                .isEqualTo("jdbc:postgresql://db/inkboard");
    }

    @Test
    void theTestsUseTheSameSessionOptionsAsProduction() {
        assertThat(TestPostgres.SESSION_OPTIONS).isEqualTo(DataSourceProperties.SESSION_OPTIONS);
        String plain = "jdbc:postgresql://localhost:5432/x";
        assertThat(TestPostgres.withProfile(plain, false))
                .isEqualTo(DataSourceProperties.jdbcUrl(plain, DataSourceProperties.Profile.REQUESTS));
        assertThat(TestPostgres.withProfile(plain, true))
                .isEqualTo(DataSourceProperties.jdbcUrl(plain, DataSourceProperties.Profile.MAINTENANCE));
    }

    @Test
    void providesUrlUserAndPasswordFromTheConfigurationAndCreatesTheDataDirectory(@TempDir Path temp) {
        Path dataDir = temp.resolve("inkboard-data");
        System.setProperty(DataDir.PROPERTY, dataDir.toString());
        System.setProperty(DatabaseConfig.URL, "jdbc:postgresql://db:5432/inkboard");
        System.setProperty(DatabaseConfig.USER, "ink");
        System.setProperty(DatabaseConfig.PASSWORD, "geheim");

        Properties properties = new DataSourceProperties().provides();

        assertThat(properties).containsOnlyKeys("JdbcUrl", "UserName", "Password");
        assertThat(properties.getProperty("JdbcUrl")).startsWith("jdbc:postgresql://db:5432/inkboard?options=");
        assertThat(properties.getProperty("UserName")).isEqualTo("ink");
        assertThat(properties.getProperty("Password")).isEqualTo("geheim");
        assertThat(dataDir).isDirectory();
    }

    @Test
    void defaultsAndPasswordFile(@TempDir Path temp) throws Exception {
        Path secret = Files.writeString(temp.resolve("pw"), "aus-der-datei\n");

        DatabaseConfig defaults = DatabaseConfig.resolve(name -> Optional.empty());
        DatabaseConfig fromFile = DatabaseConfig.resolve(name -> name.equals(DatabaseConfig.PASSWORD_FILE)
                ? Optional.of(secret.toString()) : Optional.empty());

        assertThat(defaults).isEqualTo(new DatabaseConfig(DatabaseConfig.DEFAULT_URL, "inkboard", ""));
        assertThat(fromFile.password()).isEqualTo("aus-der-datei");
        assertThat(fromFile.toString()).doesNotContain("aus-der-datei");
    }

    @Test
    void misconfigurationsNameTheEnvironmentVariable(@TempDir Path temp) {
        assertThatThrownBy(() -> DatabaseConfig.resolve(name -> name.equals(DatabaseConfig.URL)
                ? Optional.of("jdbc:h2:file:/data/inkboard") : Optional.empty()))
                .isInstanceOf(DatabaseConfigException.class).hasMessageContaining("INKBOARD_DB_URL");
        assertThatThrownBy(() -> DatabaseConfig.resolve(name -> name.startsWith("inkboard.db.password")
                ? Optional.of("x") : Optional.empty()))
                .isInstanceOf(DatabaseConfigException.class)
                .hasMessageContaining("INKBOARD_DB_PASSWORD").hasMessageContaining("INKBOARD_DB_PASSWORD_FILE");
        assertThatThrownBy(() -> DatabaseConfig.resolve(name -> name.equals(DatabaseConfig.PASSWORD_FILE)
                ? Optional.of(temp.resolve("missing").toString()) : Optional.empty()))
                .isInstanceOf(DatabaseConfigException.class).hasMessageContaining("INKBOARD_DB_PASSWORD_FILE");
    }

    @Test
    void anUnusableDirectoryFailsInsteadOfProducingAUrl(@TempDir Path temp) throws Exception {
        Path file = Files.createFile(temp.resolve("file"));
        System.setProperty(DataDir.PROPERTY, file.resolve("data").toString());

        assertThatThrownBy(() -> new DataSourceProperties().provides())
                .isInstanceOf(DataDirException.class)
                .hasMessageContaining("INKBOARD_DATA_DIR");
    }
}
