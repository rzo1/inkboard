package dev.inkboard.waste.subscription;

import dev.inkboard.spi.net.UrlRedaction;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.waste.http.FeedUrls;
import dev.inkboard.waste.web.Inputs;
import jakarta.json.JsonObject;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * The editable properties of a subscription, validated: the JSON of the admin API merged into the current values
 * ({@code null} when creating).
 *
 * <p>JSON: {@code {name, url, username?, password?, enabled?, refreshHours?: 1..168}}. On update an absent
 * {@code password} keeps the stored one, a string replaces it, {@code null} or {@code ""} removes it.
 */
public record SubscriptionInput(String name, URI url, String username, PasswordChange passwordChange,
        String password, boolean enabled, int refreshHours) {

    public static final int MAX_NAME = 100;
    public static final int MAX_USERNAME = 200;
    public static final int MAX_PASSWORD = 1000;
    public static final int MIN_REFRESH_HOURS = 1;
    public static final int MAX_REFRESH_HOURS = 168;
    /** Waste calendars change rarely: once a day is plenty. */
    public static final int DEFAULT_REFRESH_HOURS = 24;

    /** What an update does with the stored password. */
    public enum PasswordChange {
        KEEP, SET, CLEAR
    }

    /**
     * @throws ApiError 400 {@code validation_failed} with one detail per problem
     */
    public static SubscriptionInput merge(Subscription base, JsonObject json) {
        List<String> problems = new ArrayList<>();
        String name = base == null ? null : base.name();
        if (base == null || json.containsKey("name")) {
            name = Inputs.singleLine(Inputs.string(json, "name", problems), "name", MAX_NAME, problems);
        }
        URI url = base == null ? null : base.url();
        if (base == null || json.containsKey("url")) {
            StringBuilder problem = new StringBuilder();
            url = FeedUrls.parse(Inputs.string(json, "url", problems), problem).orElse(null);
            if (url == null) {
                problems.add("url: " + problem);
            }
        }
        String username = base == null ? null : base.username();
        if (json.containsKey("username")) {
            String value = Inputs.string(json, "username", problems);
            if (value == null || value.isBlank()) {
                username = null;
            } else if (value.strip().length() > MAX_USERNAME || value.indexOf(':') >= 0
                    || value.chars().anyMatch(Character::isISOControl)) {
                problems.add("username: must have at most " + MAX_USERNAME
                        + " characters, no ':' and no control characters");
            } else {
                username = value.strip();
            }
        }
        PasswordChange change = base == null ? PasswordChange.CLEAR : PasswordChange.KEEP;
        String password = null;
        if (json.containsKey("password")) {
            String value = Inputs.string(json, "password", problems);
            if (value == null || value.isEmpty()) {
                change = PasswordChange.CLEAR;
            } else if (value.length() > MAX_PASSWORD || value.chars().anyMatch(c -> c == '\r' || c == '\n')) {
                problems.add("password: must have at most " + MAX_PASSWORD + " characters and no line breaks");
            } else {
                change = PasswordChange.SET;
                password = value;
            }
        }
        boolean enabled = base == null || base.enabled();
        Boolean enabledValue = Inputs.bool(json, "enabled", problems);
        if (enabledValue != null) {
            enabled = enabledValue;
        }
        int refreshHours = base == null ? DEFAULT_REFRESH_HOURS : base.refreshHours();
        Integer hours = Inputs.integer(json, "refreshHours", MIN_REFRESH_HOURS, MAX_REFRESH_HOURS, problems);
        if (hours != null) {
            refreshHours = hours;
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return new SubscriptionInput(name, url, username, change, password, enabled, refreshHours);
    }

    /** Neither the password nor the URL's path and query. */
    @Override
    public String toString() {
        return "SubscriptionInput[name=" + name + ", url=" + (url == null ? null : UrlRedaction.redact(url))
                + ", username=" + username + ", passwordChange=" + passwordChange + ", password="
                + (password == null ? "none" : "***") + ", enabled=" + enabled + ", refreshHours=" + refreshHours
                + "]";
    }
}
