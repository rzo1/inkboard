package dev.inkboard.app.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Adversary M6c round 2 (MAJOR): following the shipped setup steps, the Inkboard container cannot read its own
 * database password on a Linux host (TrueNAS SCALE).
 *
 * <p>{@code docker-compose.yml} and {@code README.md} say
 * {@code openssl rand ... > secrets/db_password.txt && chmod 600 secrets/db_password.txt}, and the
 * {@code inkboard} service runs as {@code user: "568:568"} with that file as a compose secret. Without swarm,
 * {@code docker compose} bind-mounts a file secret into {@code /run/secrets/} with the host file's owner and mode.
 * The file belongs to whoever created it (root, or the TrueNAS admin user, never 568), mode 600: UID 568 gets
 * "Permission denied", {@code DatabaseConfig} refuses the password file, the deployment is aborted and the server
 * answers 404 forever (no exit, so the restart policy never helps). The postgres service is not affected (its
 * entrypoint reads the file as root before dropping privileges), which hides the problem until Inkboard starts.
 *
 * <p>Verified by hand with Docker Compose v5.8 on the Docker VM (a Linux path): {@code -rw------- 0 0
 * /run/secrets/db_password}, {@code cat: can't open '/run/secrets/db_password': Permission denied}. (On Docker
 * Desktop for Mac the virtiofs share fakes the owner as the reading UID, so a run from a macOS checkout
 * passes and proves nothing; this test therefore creates the file on the Linux side.)
 *
 * <p>This test reproduces the documented steps literally on a Linux file system (a Docker volume), then reads the
 * file as UID/GID 568 the way the bind-mounted secret is read. Expected: the documented setup lets UID 568 read
 * its secret (e.g. {@code chown 568:568} / {@code chmod 640} with group 568 documented, or a compose secret
 * with {@code uid/gid/mode} that docker compose honours, verified on Linux).
 */
class ComposeSecretPermissionAdversaryIT {

    private static final Path ROOT = Path.of(System.getProperty("user.dir")).getParent();

    @Test
    void theDocumentedSecretFileIsReadableByTheInkboardUser() throws Exception {
        String compose = Files.readString(ROOT.resolve("docker-compose.yml"), StandardCharsets.UTF_8);
        String readme = Files.readString(ROOT.resolve("README.md"), StandardCharsets.UTF_8);
        // the shipped setup this test reproduces
        assertThat(compose).contains("user: \"568:568\"").contains("file: ./secrets/db_password.txt")
                .contains("INKBOARD_DB_PASSWORD_FILE: /run/secrets/db_password");
        // adapted by the builder (M6c round 2) as this check asks: the setup steps now say chown 568:568 + chmod 400
        boolean documentsChown = compose.contains("chown 568:568 secrets/db_password.txt")
                && compose.contains("chmod 400 secrets/db_password.txt")
                && readme.contains("chown 568:568 secrets/db_password.txt")
                && readme.contains("chmod 400 secrets/db_password.txt");
        assertThat(documentsChown).as("setup steps say chown 568:568 + chmod 400 (else adapt this test)").isTrue();

        String volume = "inkboard-adv-m6c-r2-secret-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            run("docker", "volume", "create", volume);
            // the README steps, as the (root) admin of the NAS runs them
            run("docker", "run", "--rm", "-v", volume + ":/app", "-w", "/app", "alpine:3", "sh", "-c",
                    "mkdir -p secrets && head -c 32 /dev/urandom | base64 | tr -d '\\n' > secrets/db_password.txt"
                            + " && chown 568:568 secrets/db_password.txt && chmod 400 secrets/db_password.txt");
            // what the inkboard service (user 568:568) sees of the bind-mounted secret
            Result read = run("docker", "run", "--rm", "--user", "568:568", "-v", volume + ":/app:ro", "alpine:3",
                    "sh", "-c", "ls -ln /app/secrets/db_password.txt; cat /app/secrets/db_password.txt >/dev/null"
                            + " && echo READ_OK || echo READ_FAILED");
            assertThat(read.output())
                    .as("UID 568 reads the secret created as documented (created by root, chown 568:568, chmod 400)")
                    .contains("READ_OK");
        } finally {
            run("docker", "volume", "rm", "-f", volume);
        }
    }

    private record Result(int exit, String output) {
    }

    private static Result run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(new ArrayList<>(List.of(command))).redirectErrorStream(true).start();
        byte[] out = process.getInputStream().readAllBytes();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
        }
        return new Result(process.exitValue(), new String(out, StandardCharsets.UTF_8));
    }
}
