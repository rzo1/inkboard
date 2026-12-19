package dev.inkboard.wifi.qr;

import java.util.Objects;

/**
 * What a phone needs to join a network: the content of the QR code. Holds the decrypted password, so it exists
 * only while a widget is rendered; {@link #toString()} never shows the password.
 *
 * @param ssid     network name
 * @param security authentication type
 * @param password plain password, {@code null} exactly for {@link WifiSecurity#NOPASS}
 * @param hidden   the network does not broadcast its name (the phone must probe for it)
 */
public record WifiCredentials(String ssid, WifiSecurity security, String password, boolean hidden) {

    public WifiCredentials {
        Objects.requireNonNull(ssid, "ssid");
        Objects.requireNonNull(security, "security");
        if (security.hasPassword() == (password == null)) {
            throw new IllegalArgumentException(security.hasPassword() ? "a password is required for this type"
                    : "an open network has no password");
        }
    }

    /** The QR code's text, see {@link WifiPayload}. */
    public String payload() {
        return WifiPayload.of(this);
    }

    @Override
    public String toString() {
        return "WifiCredentials[ssid=" + ssid + ", security=" + security.wireName() + ", password="
                + (password == null ? "none" : "***") + ", hidden=" + hidden + "]";
    }
}
