package dev.inkboard.wifi.store;

import dev.inkboard.wifi.qr.WifiSecurity;

/**
 * A network as the API and the editor see it: everything except the password, of which only its existence is
 * known ({@link #hasPassword()}).
 */
public record WifiNetwork(long id, String name, String ssid, WifiSecurity security, boolean hidden,
        boolean hasPassword, int version, long createdMs, long updatedMs) {
}
