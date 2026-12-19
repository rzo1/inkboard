package dev.inkboard.core.security;

import dev.inkboard.core.StartupTask;
import dev.inkboard.core.config.DataDirectory;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM encryption of secrets at rest with the key file of the data directory.
 *
 * <p>Format of an encrypted value: {@code v1:<base64url(12 byte nonce | ciphertext | 16 byte tag)>}.
 * A fresh random nonce per value; the version prefix is authenticated as associated data.
 */
@ApplicationScoped
public class AesGcmSecretCipher implements SecretCipher, StartupTask {

    private static final String PREFIX = "v1:";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecureRandom random = new SecureRandom();
    private volatile SecretKey key;

    @Inject
    private DataDirectory dataDirectory;

    /** For CDI. */
    public AesGcmSecretCipher() {
    }

    /** For tests and tools: a cipher with a given 32 byte key. */
    public AesGcmSecretCipher(byte[] keyBytes) {
        this.key = toKey(keyBytes);
    }

    /** Creates or reads the key file at startup, so a problem with it stops the start. */
    @Override
    public void onStartup() {
        key();
    }

    @Override
    public int order() {
        return 10;
    }

    private SecretKey key() {
        SecretKey current = key;
        if (current == null) {
            synchronized (this) {
                current = key;
                if (current == null) {
                    current = toKey(SecretKeyFile.loadOrCreate(dataDirectory.resolve(SecretKeyFile.FILE_NAME)));
                    key = current;
                }
            }
        }
        return current;
    }

    private static SecretKey toKey(byte[] keyBytes) {
        if (keyBytes.length != SecretKeyFile.KEY_BYTES) {
            throw new IllegalArgumentException("The key must have " + SecretKeyFile.KEY_BYTES + " bytes");
        }
        return new SecretKeySpec(keyBytes, "AES");
    }

    @Override
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            throw new IllegalArgumentException("Nothing to encrypt");
        }
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(PREFIX.getBytes(StandardCharsets.US_ASCII));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, all, 0, nonce.length);
            System.arraycopy(encrypted, 0, all, nonce.length, encrypted.length);
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(all);
        } catch (GeneralSecurityException e) {
            throw new SecretException("Encryption failed: " + e.getClass().getSimpleName(), e);
        }
    }

    @Override
    public String decrypt(String encrypted) {
        if (encrypted == null || !encrypted.startsWith(PREFIX)) {
            throw new SecretException("Not an encrypted value");
        }
        try {
            byte[] all = Base64.getUrlDecoder().decode(encrypted.substring(PREFIX.length()));
            if (all.length < NONCE_BYTES + TAG_BITS / 8) {
                throw new SecretException("Encrypted value is too short");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, all, 0, NONCE_BYTES));
            cipher.updateAAD(PREFIX.getBytes(StandardCharsets.US_ASCII));
            return new String(cipher.doFinal(all, NONCE_BYTES, all.length - NONCE_BYTES), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new SecretException("Encrypted value is not valid base64");
        } catch (GeneralSecurityException e) {
            // wrong key or modified value; no details that depend on the content
            throw new SecretException("Encrypted value cannot be decrypted with the key of this installation");
        }
    }
}
