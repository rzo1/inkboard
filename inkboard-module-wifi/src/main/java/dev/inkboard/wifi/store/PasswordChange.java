package dev.inkboard.wifi.store;

/** What an update does with the stored password ("write-only" field of the API). */
public enum PasswordChange {
    /** The request has no {@code password} member: keep the stored one. */
    KEEP,
    /** A new password. */
    SET,
    /** {@code "password": null} or {@code ""}: remove it (only valid for an open network). */
    CLEAR
}
