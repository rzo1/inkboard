package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Library versions come from the TomEE BOM ({@code org.apache.tomee.bom:tomee-microprofile}), but plugin dependencies
 * cannot take versions from a BOM. The OpenJPA enhancer (openjpa-maven-plugin) and its shaded ASM are therefore set by
 * the properties {@code version.plugin.openjpa} and {@code version.plugin.xbean-asm} of the parent POM. This test
 * compares them with the OpenJPA and xbean-asm9-shaded versions the BOM puts on this module's test class path, so a
 * TomEE upgrade that changes OpenJPA fails the build until the enhancer follows.
 */
class TomEeBomConsistencyTest {

    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();

    private static String property(String name) throws IOException {
        Matcher matcher = Pattern.compile("<" + Pattern.quote(name) + ">([^<]+)<")
                .matcher(Files.readString(ROOT.resolve("pom.xml")));
        assertThat(matcher.find()).as("property %s in pom.xml", name).isTrue();
        return matcher.group(1).trim();
    }

    /** Version of the one jar of {@code groupId:artifactId} on the class path, from its Maven pom.properties. */
    private static String classPathVersion(String groupId, String artifactId) throws IOException {
        List<URL> found = Collections.list(TomEeBomConsistencyTest.class.getClassLoader()
                .getResources("META-INF/maven/" + groupId + "/" + artifactId + "/pom.properties"));
        assertThat(found).as("%s:%s on the test class path", groupId, artifactId).hasSize(1);
        Properties properties = new Properties();
        try (InputStream in = found.getFirst().openStream()) {
            properties.load(in);
        }
        return properties.getProperty("version");
    }

    @Test
    void openJpaEnhancerMatchesTheOpenJpaOfTheTomEeBom() throws IOException {
        assertThat(property("version.plugin.openjpa"))
                .as("version.plugin.openjpa must equal the OpenJPA version of the TomEE BOM")
                .isEqualTo(classPathVersion("org.apache.openjpa", "openjpa"));
    }

    @Test
    void enhancerAsmMatchesTheXbeanAsmOfTheTomEeBom() throws IOException {
        assertThat(property("version.plugin.xbean-asm"))
                .as("version.plugin.xbean-asm must equal the xbean-asm9-shaded version of the TomEE BOM")
                .isEqualTo(classPathVersion("org.apache.xbean", "xbean-asm9-shaded"));
    }
}
