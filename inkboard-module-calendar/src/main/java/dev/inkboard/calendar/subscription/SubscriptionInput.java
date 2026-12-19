package dev.inkboard.calendar.subscription;

import dev.inkboard.calendar.ics.SubscriptionUrls;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.web.ApiError;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The editable properties of a subscription, validated. Built by merging the JSON of the admin API
 * into the current values ({@code null} when creating).
 *
 * <p>JSON: {@code {name, kind: caldav|ics, url, username?, password?, ownerPersonId?: "2"|null,
 * color?: "#rrggbb"|null, grayTone?: 0..15|null, enabled?, refreshMinutes?: 5..1440}}. The password is
 * never sent back; on update an absent {@code password} keeps the stored one, a string replaces it,
 * {@code null} or {@code ""} removes it.
 *
 * @param passwordChange what to do with the stored password
 * @param password       the new password if {@code passwordChange == SET}
 */
public record SubscriptionInput(String name, SubscriptionKind kind, URI url, String username,
        PasswordChange passwordChange, String password, PersonRef owner, String color, Integer grayTone,
        boolean enabled, int refreshMinutes) {

    public static final int MAX_NAME = 100;
    public static final int MAX_URL = 2048;
    public static final int MAX_USERNAME = 200;
    public static final int MAX_PASSWORD = 1000;
    public static final int MIN_REFRESH_MINUTES = 5;
    public static final int MAX_REFRESH_MINUTES = 1440;
    public static final int DEFAULT_REFRESH_MINUTES = 30;

    /** Neither the password nor the URL's path and query (a feed URL is often a secret). */
    @Override
    public String toString() {
        return "SubscriptionInput[name=" + name + ", kind=" + kind + ", url="
                + (url == null ? null : dev.inkboard.spi.net.UrlRedaction.redact(url)) + ", username=" + username
                + ", passwordChange=" + passwordChange + ", password=" + (password == null ? "none" : "***")
                + ", owner=" + owner + ", color=" + color + ", grayTone=" + grayTone + ", enabled=" + enabled
                + ", refreshMinutes=" + refreshMinutes + "]";
    }

    /** What an update does with the stored password. */
    public enum PasswordChange {
        KEEP, SET, CLEAR
    }

    /**
     * @param base current values or {@code null} (create: name, kind and url are required)
     * @throws ApiError 400 {@code validation_failed} with one detail per problem
     */
    public static SubscriptionInput merge(Subscription base, JsonObject json) {
        List<String> problems = new ArrayList<>();
        String name = base == null ? null : base.name();
        if (base == null || json.containsKey("name")) {
            String value = string(json, "name", problems);
            Optional<String> problem = Texts.problem(value, MAX_NAME);
            if (problem.isPresent()) {
                problems.add("name: " + problem.get());
            } else {
                name = value.strip();
            }
        }
        SubscriptionKind kind = base == null ? null : base.kind();
        if (base == null || json.containsKey("kind")) {
            String value = string(json, "kind", problems);
            Optional<SubscriptionKind> parsed = SubscriptionKind.parse(value);
            if (parsed.isEmpty()) {
                problems.add("kind: must be caldav or ics");
            } else {
                kind = parsed.get();
            }
        }
        URI url = base == null ? null : base.url();
        if (base == null || json.containsKey("url")) {
            String value = string(json, "url", problems);
            Optional<URI> parsed = url(value, problems);
            if (parsed.isPresent()) {
                url = parsed.get();
            }
        }
        String username = base == null ? null : base.username();
        if (json.containsKey("username")) {
            String value = string(json, "username", problems);
            if (value == null || value.isBlank()) {
                username = null;
            } else {
                Optional<String> problem = Texts.problem(value, MAX_USERNAME);
                if (problem.isPresent()) {
                    problems.add("username: " + problem.get());
                } else if (value.indexOf(':') >= 0) {
                    problems.add("username: must not contain ':'");
                } else {
                    username = value.strip();
                }
            }
        }
        PasswordChange passwordChange = PasswordChange.KEEP;
        String password = null;
        if (json.containsKey("password")) {
            String value = string(json, "password", problems);
            if (value == null || value.isEmpty()) {
                passwordChange = PasswordChange.CLEAR;
            } else if (value.length() > MAX_PASSWORD) {
                problems.add("password: must have at most " + MAX_PASSWORD + " characters");
            } else if (Texts.characterProblem(value).isPresent()) {
                problems.add("password: " + Texts.characterProblem(value).get());
            } else {
                passwordChange = PasswordChange.SET;
                password = value;
            }
        }
        PersonRef owner = base == null ? PersonRef.SHARED : base.owner();
        if (json.containsKey("ownerPersonId")) {
            JsonValue value = json.get("ownerPersonId");
            if (value == JsonValue.NULL) {
                owner = PersonRef.SHARED;
            } else if (value instanceof JsonString text && PersonRef.isValidId(text.getString())) {
                owner = PersonRef.parseId(text.getString()).orElseThrow();
            } else if (value instanceof JsonNumber number && number.isIntegral() && number.longValue() > 0) {
                owner = PersonRef.of(number.longValue());
            } else {
                problems.add("ownerPersonId: must be a person id or null");
            }
        }
        String color = base == null ? null : base.color();
        if (json.containsKey("color")) {
            String value = string(json, "color", problems);
            if (value == null || value.isBlank()) {
                color = null;
            } else if (!value.strip().matches("#[0-9a-fA-F]{6}")) {
                problems.add("color: must be #rrggbb");
            } else {
                color = value.strip().toLowerCase(Locale.ROOT);
            }
        }
        Integer grayTone = base == null ? null : base.grayTone();
        if (json.containsKey("grayTone")) {
            JsonValue value = json.get("grayTone");
            if (value == JsonValue.NULL) {
                grayTone = null;
            } else {
                Integer number = integer(json, "grayTone", problems);
                if (number != null && (number < 0 || number > 15)) {
                    problems.add("grayTone: must be between 0 and 15");
                } else if (number != null) {
                    grayTone = number;
                }
            }
        }
        boolean enabled = base == null || base.enabled();
        if (json.containsKey("enabled") && json.get("enabled") != JsonValue.NULL) {
            JsonValue value = json.get("enabled");
            if (value == JsonValue.TRUE || value == JsonValue.FALSE) {
                enabled = value == JsonValue.TRUE;
            } else {
                problems.add("enabled: must be true or false");
            }
        }
        int refreshMinutes = base == null ? DEFAULT_REFRESH_MINUTES : base.refreshMinutes();
        if (json.containsKey("refreshMinutes") && json.get("refreshMinutes") != JsonValue.NULL) {
            Integer number = integer(json, "refreshMinutes", problems);
            if (number != null && (number < MIN_REFRESH_MINUTES || number > MAX_REFRESH_MINUTES)) {
                problems.add("refreshMinutes: must be between " + MIN_REFRESH_MINUTES + " and " + MAX_REFRESH_MINUTES);
            } else if (number != null) {
                refreshMinutes = number;
            }
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return new SubscriptionInput(name, kind, url, username, passwordChange, password, owner, color, grayTone,
                enabled, refreshMinutes);
    }

    /**
     * A feed URL as users paste it: {@code webcal(s)://} becomes {@code https://}; only absolute http(s)
     * URLs with a host and without {@code user:password@}. Where the host points to is checked by the
     * SSRF guard at every fetch, not here (no DNS lookups while saving).
     */
    static Optional<URI> url(String value, List<String> problems) {
        if (value == null || value.isBlank()) {
            problems.add("url: required");
            return Optional.empty();
        }
        if (value.strip().length() > MAX_URL) {
            problems.add("url: must have at most " + MAX_URL + " characters");
            return Optional.empty();
        }
        if (Texts.characterProblem(value.strip()).isPresent()) {
            problems.add("url: must not contain control characters");
            return Optional.empty();
        }
        URI uri;
        try {
            uri = SubscriptionUrls.parse(value);
        } catch (IllegalArgumentException e) {
            problems.add("url: not a valid URL");
            return Optional.empty();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!uri.isAbsolute() || uri.isOpaque() || !(scheme.equals("http") || scheme.equals("https"))) {
            problems.add("url: must be an http, https or webcal URL");
            return Optional.empty();
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            problems.add("url: has no valid host name");
            return Optional.empty();
        }
        if (uri.getRawUserInfo() != null) {
            problems.add("url: must not contain a user name or password; use the credential fields");
            return Optional.empty();
        }
        return Optional.of(uri);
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

    private static Integer integer(JsonObject json, String key, List<String> problems) {
        JsonValue value = json.get(key);
        if (value instanceof JsonNumber number) {
            try {
                return number.bigDecimalValue().intValueExact();
            } catch (ArithmeticException e) {
                problems.add(key + ": must be a whole number");
                return null;
            }
        }
        problems.add(key + ": must be a number");
        return null;
    }
}
