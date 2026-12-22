package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The Dockerfile at the repository root against the POMs: the image gets the same TomEE, Log4j2 and PostgreSQL
 * driver versions as tomee:run and the DistributionIT distribution ({@code <libs>} of inkboard-app), the same
 * container files, and the compose file uses the image's healthcheck. The image itself is built and run by
 * {@code scripts/docker-check.sh} (needs Docker; see guide/configuration.md, "Docker image").
 */
class DockerfileTest {

    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();

    private static String read(String file) throws IOException {
        return Files.readString(ROOT.resolve(file));
    }

    private static String group(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertThat(matcher.find()).as(regex).isTrue();
        return matcher.group(1);
    }

    @Test
    void versionsOfTheImageEqualThoseOfTheBuild() throws IOException {
        String dockerfile = read("Dockerfile");
        String pom = read("pom.xml");
        assertThat(group(dockerfile, "ARG TOMEE_VERSION=(\\S+)")).isEqualTo(group(pom, "<version.tomee>([^<]+)<"));
        assertThat(group(dockerfile, "ARG LOG4J_VERSION=(\\S+)")).isEqualTo(group(pom, "<version.log4j2>([^<]+)<"));
        assertThat(group(dockerfile, "ARG POSTGRESQL_VERSION=(\\S+)"))
                .isEqualTo(group(pom, "<version.postgresql>([^<]+)<"));
    }

    @Test
    void theImageGetsTheContainerChangesOfThePluginConfiguration() throws IOException {
        String dockerfile = read("Dockerfile");
        String appPom = read("inkboard-app/pom.xml");
        // the same lib/ changes as <libs>
        assertThat(appPom).contains("<lib>remove:slf4j-jdk14</lib>");
        assertThat(dockerfile).contains("rm lib/slf4j-jdk14-*.jar");
        for (String jar : new String[] {"log4j-api", "log4j-core", "log4j-jul", "log4j-slf4j2-impl"}) {
            assertThat(appPom).contains("org.apache.logging.log4j:" + jar + ":${version.log4j2}");
            assertThat(dockerfile).contains("/" + jar + "-${LOG4J_VERSION}.jar /tmp/lib/");
        }
        assertThat(appPom).contains("org.postgresql:postgresql:${version.postgresql}");
        assertThat(dockerfile).contains("/postgresql-${POSTGRESQL_VERSION}.jar /tmp/lib/");
        // Inkboard's own container jars and configuration files
        assertThat(dockerfile).contains("inkboard-app/target/tomee-lib/inkboard-resolver.jar",
                "inkboard-app/target/tomee-lib/inkboard-tomcat.jar", "inkboard-app/src/main/tomee/bin/setenv.sh",
                "inkboard-app/src/main/tomee/conf/server.xml inkboard-app/src/main/tomee/conf/log4j2.xml");
        String ignore = read(".dockerignore");
        assertThat(ignore).contains("!inkboard-app/target/inkboard.war",
                "!inkboard-app/target/tomee-lib/inkboard-resolver.jar",
                "!inkboard-app/target/tomee-lib/inkboard-tomcat.jar", "!inkboard-app/src/main/tomee/", "!docker/");
        // what the image build replaces in server.xml is there to replace (else the build fails)
        String serverXml = read("inkboard-app/src/main/tomee/conf/server.xml");
        assertThat(serverXml).contains("<Server port=\"8005\" shutdown=\"SHUTDOWN\">", "autoDeploy=\"true\"",
                "<Listener className=\"dev.inkboard.tomcat.ApplicationStartGuard\" />");
        assertThat(read("inkboard-app/src/main/tomee/bin/setenv.sh")).contains("lib/inkboard-resolver.jar");
    }

    @Test
    void imageRunsAsTheTrueNasAppsUserWithHealthcheckAndSigterm() throws IOException {
        String dockerfile = read("Dockerfile");
        assertThat(dockerfile).contains("FROM ${BASE}", "ARG BASE=eclipse-temurin:25-jre-alpine", "USER 568:568",
                "VOLUME /data", "EXPOSE 8080", "CMD [\"/usr/local/bin/inkboard-healthcheck\"]",
                "ENTRYPOINT [\"/usr/local/tomee/bin/catalina.sh\", \"run\"]");
        assertThat(read("docker/HealthProbe.java")).contains("status == 200 ? 0 : 1", "setInstanceFollowRedirects(false)");
        String compose = read("docker-compose.yml");
        // a tmpfs with options is root:root 755 unless uid/gid/mode are given (found by scripts/docker-check.sh)
        assertThat(compose).contains("user: \"568:568\"", "read_only: true",
                "/usr/local/tomee/temp:size=256m,uid=568,gid=568,mode=0700",
                "/usr/local/tomee/work:size=64m,uid=568,gid=568,mode=0700",
                "/usr/local/tomee/logs:size=16m,uid=568,gid=568,mode=0700", "/tmp:size=64m,mode=1777",
                "/usr/local/bin/inkboard-healthcheck",
                "restart: unless-stopped", "stop_grace_period: 30s");
    }
}
