package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The packaged resolver guard ({@code target/tomee-lib/inkboard-resolver.jar}, as copied into the container's
 * {@code lib/} and put on the JVM class path by {@code setenv.sh}) in a fresh JVM.
 *
 * <p>The JDK ignores every {@code InetAddressResolverProvider} as soon as {@code -Djdk.net.hosts.file} is set, so a
 * fake DNS answer cannot reach the JVM-wide resolver. The test therefore proves the two halves separately, both with
 * the packaged jar: (1) without a hosts file the JVM-wide resolver is the guard (the self-check marker name answers,
 * normal names still resolve); (2) the provider the JDK discovers through the jar's {@code META-INF/services} entry,
 * wrapped around a built-in resolver whose answer is the cloud metadata address 169.254.169.254 (also as 6to4),
 * refuses it, while LAN, loopback and unique-local answers pass: this layer sees every lookup of the JVM, also the
 * server's own infrastructure (the PostgreSQL service {@code db} with an IPv6 ULA on a dual-stack Docker network,
 * {@code localhost} in development), so loopback and ULA are left to the URL guard, which knows a lookup is an
 * outbound fetch. The jar is self-contained: the child JVM has only the jar and the test classes (no SPI jar), so the
 * address classification compiled into it is used. Without the jar neither happens.
 */
class ResolverGuardIT {

    private static List<String> probe(boolean withGuard, String... args) throws Exception {
        String jar = System.getProperty("inkboard.it.resolver.jar");
        assertThat(jar).isNotNull();
        assertThat(new File(jar)).exists();
        String testClasses = Path.of(ResolverProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toString();
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.add("--add-exports");
        command.add("java.base/sun.net=ALL-UNNAMED");
        command.add("-cp");
        command.add(withGuard ? jar + File.pathSeparator + testClasses : testClasses);
        command.add(ResolverProbe.class.getName());
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines().toList();
    }

    @Test
    void theGuardIsTheJvmWideResolverWhenTheJarIsOnTheClassPath() throws Exception {
        List<String> guarded = probe(true, "jvm", "inkboard-resolver-check.invalid", "localhost");
        assertThat(guarded.getFirst()).isEqualTo("inkboard-resolver-check.invalid=192.0.2.84");
        assertThat(guarded.get(1)).startsWith("localhost=").contains("127.0.0.1");

        List<String> plain = probe(false, "jvm", "inkboard-resolver-check.invalid");
        assertThat(plain.getFirst()).startsWith("inkboard-resolver-check.invalid=BLOCKED");
    }

    @Test
    void theDiscoveredProviderRefusesMetadataAnswers() throws Exception {
        Path hosts = Files.createTempFile("inkboard-hosts", ".txt");
        try {
            Files.writeString(hosts, """
                    127.0.0.1 rebind.inkboard.test
                    192.168.1.20 lanfeed.inkboard.test
                    169.254.169.254 metadata.inkboard.test
                    192.168.1.10 nas.inkboard.test
                    127.0.0.1 local.inkboard.test
                    fdd0:0:0:3::3 db.inkboard.test
                    2002:a9fe:a9fe::1 sixtofour.inkboard.test
                    """);
            List<String> guarded = probe(true, "hosts", hosts.toString(), "metadata.inkboard.test",
                    "nas.inkboard.test", "local.inkboard.test", "db.inkboard.test", "sixtofour.inkboard.test",
                    "inkboard-resolver-check.invalid", "+rebind.inkboard.test", "+lanfeed.inkboard.test");
            assertThat(guarded).containsExactly(
                    "provider=inkboard-guarded-resolver",
                    "metadata.inkboard.test=BLOCKED: metadata.inkboard.test: resolves to a link-local or metadata "
                            + "address (blocked by the Inkboard resolver guard)",
                    "nas.inkboard.test=192.168.1.10",
                    "local.inkboard.test=127.0.0.1",
                    "db.inkboard.test=fdd0:0:0:3:0:0:0:3",
                    "sixtofour.inkboard.test=BLOCKED: sixtofour.inkboard.test: resolves to a link-local or metadata "
                            + "address (blocked by the Inkboard resolver guard)",
                    "inkboard-resolver-check.invalid=192.0.2.84",
                    // a registered outbound fetch host answering loopback (rebinding after the URL check) is refused,
                    // while the unregistered ULA name db.inkboard.test above resolves
                    "rebind.inkboard.test=BLOCKED: rebind.inkboard.test: outbound fetch host resolves to a loopback "
                            + "address (blocked by the Inkboard resolver guard)",
                    "lanfeed.inkboard.test=192.168.1.20");

            List<String> plain = probe(false, "hosts", hosts.toString(), "metadata.inkboard.test");
            assertThat(plain).containsExactly("provider=none", "metadata.inkboard.test=169.254.169.254");
        } finally {
            Files.deleteIfExists(hosts);
        }
    }
}
