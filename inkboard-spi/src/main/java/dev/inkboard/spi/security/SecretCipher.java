package dev.inkboard.spi.security;

/**
 * Encrypts secrets (for example CalDAV passwords) before they are stored in the database.
 * Implemented by the core (AES-GCM with a key file in the data directory); modules inject it.
 */
public interface SecretCipher {

    /**
     * @return an opaque, self-describing text that can be stored in a VARCHAR/CLOB column;
     *         encrypting the same value twice gives different results
     */
    String encrypt(String plaintext);

    /**
     * @throws SecretException if the value was not produced by {@link #encrypt(String)} with the
     *                         current key, or was modified
     */
    String decrypt(String encrypted);

    /** A stored secret cannot be decrypted. The message never contains secret material. */
    class SecretException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public SecretException(String message) {
            super(message);
        }

        public SecretException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
