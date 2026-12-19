package dev.inkboard.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.security.SecretCipher.SecretException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SecretsTest {

    @TempDir
    Path dir;

    @Test
    void aesGcmRoundTripWithRandomNonces() {
        AesGcmSecretCipher cipher = new AesGcmSecretCipher(new byte[32]);

        String first = cipher.encrypt("App-Passwort für SOGo");
        String second = cipher.encrypt("App-Passwort für SOGo");

        assertThat(first).isNotEqualTo(second).doesNotContain("SOGo");
        assertThat(cipher.decrypt(first)).isEqualTo("App-Passwort für SOGo");
        assertThat(cipher.decrypt(cipher.encrypt(""))).isEmpty();
    }

    @Test
    void tamperedValuesAndForeignKeysAreRejectedWithoutDetails() {
        byte[] key = new byte[32];
        String encrypted = new AesGcmSecretCipher(key).encrypt("secret");
        key[0] = 1;

        assertThatThrownBy(() -> new AesGcmSecretCipher(key).decrypt(encrypted))
                .isInstanceOf(SecretException.class).hasMessageNotContaining("secret ");
        char last = encrypted.charAt(encrypted.length() - 2);
        String tampered = encrypted.substring(0, encrypted.length() - 2) + (last == 'A' ? 'B' : 'A')
                + encrypted.charAt(encrypted.length() - 1);
        assertThatThrownBy(() -> new AesGcmSecretCipher(new byte[32]).decrypt(tampered))
                .isInstanceOf(SecretException.class);
        assertThatThrownBy(() -> new AesGcmSecretCipher(new byte[32]).decrypt("plain"))
                .isInstanceOf(SecretException.class);
        assertThatThrownBy(() -> new AesGcmSecretCipher(new byte[32]).decrypt(encrypted.substring(0, 8)))
                .isInstanceOf(SecretException.class);
    }

    @Test
    void theKeyFileIsCreatedOnceOwnerOnlyAndThenReused() throws Exception {
        Path file = dir.resolve(SecretKeyFile.FILE_NAME);

        byte[] created = SecretKeyFile.loadOrCreate(file);
        byte[] loaded = SecretKeyFile.loadOrCreate(file);

        assertThat(created).hasSize(32).isEqualTo(loaded);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
    }

    @Test
    void openPermissionsAreRestrictedAndBrokenFilesAreNeverReplaced() throws Exception {
        Path file = dir.resolve(SecretKeyFile.FILE_NAME);
        Files.write(file, new byte[32]);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        SecretKeyFile.loadOrCreate(file);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");

        Files.write(file, new byte[5]);
        assertThatThrownBy(() -> SecretKeyFile.loadOrCreate(file))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("never regenerated");
        assertThat(Files.size(file)).isEqualTo(5);
    }

    /** M8 verifier note: like the data directory and the password file, the error says who may access the key. */
    @Test
    void anUnreadableKeyFileNamesProcessIdsOwnerModeAndTheChownHint() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse("root".equals(System.getProperty("user.name")),
                "root may read anything");
        Path file = dir.resolve(SecretKeyFile.FILE_NAME);
        Files.write(file, new byte[SecretKeyFile.KEY_BYTES]);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        try {
            assertThatThrownBy(() -> SecretKeyFile.loadOrCreate(file))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Secret key file " + file + " cannot be used: AccessDeniedException")
                    .hasMessageMatching("(?s).*process uid=\\d+ gid=\\d+; file owner uid=\\d+ gid=\\d+ mode=---------.*")
                    .hasMessageContaining("chown 568:568 <data dir>/secret.key && chmod 600");
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    @Test
    void aKeyFileThatCannotBeCreatedDescribesTheDataDirectory() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse("root".equals(System.getProperty("user.name")),
                "root may write anywhere");
        Path readOnly = Files.createDirectory(dir.resolve("ro"));
        Files.setPosixFilePermissions(readOnly, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assertThatThrownBy(() -> SecretKeyFile.loadOrCreate(readOnly.resolve(SecretKeyFile.FILE_NAME)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("AccessDeniedException (permission denied)")
                    .hasMessageContaining("the file does not exist")
                    .hasMessageMatching("(?s).*data directory owner uid=\\d+ gid=\\d+ mode=r-xr-xr-x.*")
                    .hasMessageContaining("chown 568:568");
        } finally {
            Files.setPosixFilePermissions(readOnly, PosixFilePermissions.fromString("rwx------"));
        }
    }
}
