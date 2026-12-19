package dev.inkboard.wifi.qr;

import java.util.Locale;
import java.util.Optional;

/**
 * The authentication type of a network as the Wi-Fi QR format names it ({@code T:} field). {@link #WPA} stands for
 * every WPA personal mode a router offers for compatibility (WPA2, WPA2/WPA3 transition, mixed): phones expect
 * {@code T:WPA} for them and pick the mode when they connect. {@link #SAE} is for a WPA3-only network (no WPA2
 * fallback): Android needs {@code T:SAE} to join it from a code; iOS joins WPA3 networks from {@code T:WPA} as well.
 */
public enum WifiSecurity {
    /** WPA / WPA2 / WPA2-WPA3 transition personal: a passphrase of 8 to 63 printable ASCII characters or 64 hex. */
    WPA("WPA"),
    /** WPA3-only personal (SAE): a password of 8 to 63 printable ASCII characters (SAE has no raw hex key). */
    SAE("SAE"),
    /** Legacy WEP: a key of 5 or 13 ASCII characters or 10 or 26 hex digits. */
    WEP("WEP"),
    /** Open network without a password. */
    NOPASS("nopass");

    private final String wireName;

    WifiSecurity(String wireName) {
        this.wireName = wireName;
    }

    /** The value of the QR code's {@code T:} field, the API and the database column. */
    public String wireName() {
        return wireName;
    }

    /** Case-insensitive: {@code WPA}, {@code SAE}, {@code WEP}, {@code nopass}. */
    public static Optional<WifiSecurity> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        for (WifiSecurity security : values()) {
            if (security.wireName.toLowerCase(Locale.ROOT).equals(normalized)) {
                return Optional.of(security);
            }
        }
        return Optional.empty();
    }

    /** Whether a network of this type has a password. */
    public boolean hasPassword() {
        return this != NOPASS;
    }

    /**
     * What is wrong with {@code password} for this type, or empty if it is valid. The description names the rule,
     * never the value (it ends up in API error messages).
     *
     * @param password {@code null} for "no password"
     */
    public Optional<String> passwordProblem(String password) {
        if (this == NOPASS) {
            return password == null ? Optional.empty()
                    : Optional.of("an open network (nopass) has no password");
        }
        if (password == null || password.isEmpty()) {
            return Optional.of("required for " + wireName);
        }
        if (this == SAE) {
            if (password.length() < 8 || password.length() > 63) {
                return Optional.of("a WPA3 (SAE) password has 8 to 63 characters");
            }
            return printableAscii(password) ? Optional.empty()
                    : Optional.of("a WPA3 (SAE) password may only contain printable ASCII characters (no umlauts, no "
                            + "control characters)");
        }
        if (this == WPA) {
            if (password.length() == 64) {
                return isHex(password) ? Optional.empty()
                        : Optional.of("64 characters must be hex digits (a raw WPA key); a passphrase has 8 to 63");
            }
            if (password.length() < 8 || password.length() > 63) {
                return Optional.of("a WPA passphrase has 8 to 63 characters (or 64 hex digits)");
            }
            return printableAscii(password) ? Optional.empty()
                    : Optional.of("a WPA passphrase may only contain printable ASCII characters (no umlauts, no "
                            + "control characters)");
        }
        int length = password.length();
        if ((length == 10 || length == 26) && isHex(password)) {
            return Optional.empty();
        }
        if ((length == 5 || length == 13) && printableAscii(password)) {
            return Optional.empty();
        }
        return Optional.of("a WEP key has 5 or 13 ASCII characters or 10 or 26 hex digits");
    }

    private static boolean isHex(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F')) {
                return false;
            }
        }
        return true;
    }

    private static boolean printableAscii(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                return false;
            }
        }
        return true;
    }
}
