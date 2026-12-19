package dev.inkboard.wifi.store;

import dev.inkboard.wifi.qr.WifiCredentials;

/** The result of reading a network's credentials for rendering; never an exception that could carry a secret. */
public sealed interface CredentialsLookup {

    /**
     * The network exists and its password could be decrypted.
     *
     * @param name the network's display name (the widget's default caption)
     */
    record Found(String name, WifiCredentials credentials) implements CredentialsLookup {
    }

    /** There is no network with this id (any more). */
    record Missing() implements CredentialsLookup {
    }

    /** The stored password cannot be decrypted (other key file, modified value): it must be entered again. */
    record Unreadable() implements CredentialsLookup {
    }
}
