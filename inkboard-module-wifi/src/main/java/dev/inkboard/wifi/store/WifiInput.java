package dev.inkboard.wifi.store;

import dev.inkboard.spi.web.ApiError;
import dev.inkboard.wifi.qr.WifiSecurity;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The editable properties of a network, merged from the admin API's JSON into the current values and checked for
 * shape and length. JSON: {@code {name, ssid, security: WPA|WEP|nopass, password?, hidden?}}.
 *
 * <p>The password is write-only: an absent {@code password} keeps the stored one, a string replaces it, {@code null}
 * or {@code ""} removes it. Whether the resulting password suits the security type (WPA 8 to 63 printable ASCII
 * characters or 64 hex digits, WEP 5/13 characters or 10/26 hex digits, none for {@code nopass}) is checked by
 * {@link WifiNetworkService}, which knows the stored password. Messages never contain the password.
 *
 * @param password the new password for {@link PasswordChange#SET}, otherwise {@code null}
 */
public record WifiInput(String name, String ssid, WifiSecurity security, PasswordChange passwordChange,
        String password, boolean hidden) {

    public static final int MAX_NAME = 100;
    /** IEEE 802.11: an SSID has 1 to 32 octets. */
    public static final int MAX_SSID_BYTES = 32;
    /** Longer than any valid password (64 hex digits); stops oversized input before any other check. */
    public static final int MAX_PASSWORD = 64;

    /**
     * @param base current network or {@code null} (create: {@code name} and {@code ssid} are required, the type
     *             defaults to {@code WPA})
     * @throws ApiError 400 {@code validation_failed} with one detail per problem
     */
    public static WifiInput merge(WifiNetwork base, JsonObject json) {
        List<String> problems = new ArrayList<>();
        String name = base == null ? null : base.name();
        if (base == null || json.containsKey("name")) {
            name = name(string(json, "name", problems), problems);
        }
        String ssid = base == null ? null : base.ssid();
        if (base == null || json.containsKey("ssid")) {
            ssid = ssid(string(json, "ssid", problems), problems);
        }
        WifiSecurity security = base == null ? WifiSecurity.WPA : base.security();
        if (json.containsKey("security")) {
            Optional<WifiSecurity> parsed = WifiSecurity.parse(string(json, "security", problems));
            if (parsed.isPresent()) {
                security = parsed.get();
            } else {
                problems.add("security: must be WPA, WEP or nopass");
            }
        }
        PasswordChange change = PasswordChange.KEEP;
        String password = null;
        if (json.containsKey("password")) {
            password = string(json, "password", problems);
            if (password == null || password.isEmpty()) {
                change = PasswordChange.CLEAR;
                password = null;
            } else if (password.length() > MAX_PASSWORD) {
                problems.add("password: must have at most " + MAX_PASSWORD + " characters");
                password = null;
            } else {
                change = PasswordChange.SET;
            }
        }
        boolean hidden = base != null && base.hidden();
        if (json.containsKey("hidden")) {
            JsonValue value = json.get("hidden");
            if (value == JsonValue.TRUE || value == JsonValue.FALSE) {
                hidden = value == JsonValue.TRUE;
            } else {
                problems.add("hidden: must be true or false");
            }
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return new WifiInput(name, ssid, security, change, password, hidden);
    }

    private static String string(JsonObject json, String key, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonString text) {
            return text.getString();
        }
        problems.add(key + ": must be a string");
        return null;
    }

    private static String name(String value, List<String> problems) {
        String name = value == null ? "" : value.strip();
        if (name.isEmpty()) {
            problems.add("name: required");
        } else if (name.length() > MAX_NAME) {
            problems.add("name: must have at most " + MAX_NAME + " characters");
        } else if (hasControl(name)) {
            problems.add("name: must not contain line breaks or control characters");
        }
        return name;
    }

    /**
     * The SSID exactly as entered (spaces are part of a network name), 1 to 32 bytes in UTF-8, not blank, no
     * control characters.
     */
    private static String ssid(String value, List<String> problems) {
        if (value == null || value.isBlank()) {
            problems.add("ssid: required");
            return value;
        }
        if (hasControl(value)) {
            problems.add("ssid: must not contain line breaks or control characters");
            return value;
        }
        int bytes;
        try {
            bytes = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(value)).remaining();
        } catch (CharacterCodingException e) {
            problems.add("ssid: contains invalid characters");
            return value;
        }
        if (bytes > MAX_SSID_BYTES) {
            problems.add("ssid: must have at most " + MAX_SSID_BYTES + " bytes in UTF-8 (umlauts count twice)");
        }
        return value;
    }

    /** C0 and C1 control characters and DEL. */
    static boolean hasControl(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c >= 0x7F && c <= 0x9F) {
                return true;
            }
        }
        return false;
    }

    /** Never shows the password. */
    @Override
    public String toString() {
        return "WifiInput[name=" + name + ", ssid=" + ssid + ", security=" + security.wireName() + ", password="
                + passwordChange + ", hidden=" + hidden + "]";
    }
}
