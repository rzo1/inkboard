package dev.inkboard.app.adversary;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M0 round 2 (MINOR; was opt-in while the defect existed, runs by default since the M1
 * fix: the harness waits for the HTTP port).
 *
 * <p>{@code TomeeDistribution.awaitStartup} waits for the English Tomcat message
 * {@code "Server startup in"}. Tomcat localizes that message: the distribution ships
 * {@code tomcat-i18n-fr/ja/ko/zh-CN.jar} with a translation of {@code catalina.startup}
 * (fr: "Le démarrage du serveur a pris [..] millisecondes"). The server JVM is started with the
 * build machine's default locale, so on such a machine every {@code DistributionIT} test waits
 * 120 s and fails with "TomEE did not start", although the server is up and ready. German only
 * works because {@code tomcat-i18n-de.jar} happens not to translate this one key yet.
 *
 * <p>Expected: the harness starts regardless of the JVM locale (pin {@code -Duser.language=en}
 * for the server process, or wait for the HTTP port instead of a log text).
 */
class DistributionLocaleIT {

    @Test
    void harnessStartsTheServerOnAFrenchJvm() throws Exception {
        Path work = Files.createDirectories(Path.of(System.getProperty("inkboard.it.workdir")));
        Path dataDir = Files.createTempDirectory(work, "data-locale-").toAbsolutePath();

        Method start = Class.forName("dev.inkboard.app.TomeeDistribution")
                .getDeclaredMethod("start", Map.class, Map.class);
        start.setAccessible(true);

        assertThatCode(() -> {
            try {
                Object server = start.invoke(null,
                        Map.of("INKBOARD_DATA_DIR", dataDir.toString()),
                        Map.of("user.language", "fr", "user.country", "FR"));
                ((AutoCloseable) server).close();
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }).doesNotThrowAnyException();
    }
}
