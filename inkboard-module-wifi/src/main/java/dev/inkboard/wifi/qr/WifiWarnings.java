package dev.inkboard.wifi.qr;

import java.util.ArrayList;
import java.util.List;

/**
 * Hints about values that are valid but may not work on every phone. They do not block saving and never change the
 * QR payload (no device-specific encoding).
 */
public final class WifiWarnings {

    private WifiWarnings() {
    }

    /**
     * Android (AOSP {@code addQuotationIfNeeded} in the Wi-Fi QR parser) treats a value that starts and ends with a
     * double quote as already quoted and strips the quotes, so it joins a different SSID or uses a different password.
     *
     * @param password {@code null} if unknown (kept) or none; the text never contains the value
     */
    public static List<String> of(String ssid, String password) {
        List<String> warnings = new ArrayList<>();
        if (quoted(ssid)) {
            warnings.add("ssid: starts and ends with a double quote; Android phones drop these quotes when they "
                    + "join from the QR code and may not find the network (iPhones are not affected)");
        }
        if (quoted(password)) {
            warnings.add("password: starts and ends with a double quote; Android phones drop these quotes when they "
                    + "join from the QR code and the password will be wrong (iPhones are not affected)");
        }
        return warnings;
    }

    static boolean quoted(String value) {
        return value != null && value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"");
    }
}
