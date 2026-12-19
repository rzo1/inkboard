package dev.inkboard.wifi.qr;

/**
 * The text of a Wi-Fi QR code in the de-facto format that Android, iOS and the ZXing reader understand
 * ({@code https://github.com/zxing/zxing/wiki/Barcode-Contents#wi-fi-network-config-android-ios-11}):
 *
 * <pre>
 * WIFI:T:&lt;WPA|WEP|nopass&gt;;S:&lt;ssid&gt;;P:&lt;password&gt;;H:true;;
 * </pre>
 *
 * The characters {@code \ ; , : "} in SSID and password are escaped with a backslash. {@code P:} is left out for an
 * open network, {@code H:true} is only written for a hidden network. The order of the fields is fixed, so the text
 * (and with it the QR code) is deterministic.
 */
public final class WifiPayload {

    private WifiPayload() {
    }

    public static String of(WifiCredentials credentials) {
        StringBuilder text = new StringBuilder(32 + 2 * credentials.ssid().length());
        text.append("WIFI:T:").append(credentials.security().wireName()).append(';');
        text.append("S:").append(escape(credentials.ssid())).append(';');
        if (credentials.security().hasPassword()) {
            text.append("P:").append(escape(credentials.password())).append(';');
        }
        if (credentials.hidden()) {
            text.append("H:true;");
        }
        return text.append(';').toString();
    }

    /** Backslash before each of {@code \ ; , : "}. */
    public static String escape(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"') {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }
}
