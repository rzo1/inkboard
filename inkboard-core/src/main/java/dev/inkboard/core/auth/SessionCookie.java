package dev.inkboard.core.auth;

/**
 * The session cookie: {@code HttpOnly}, {@code SameSite=Strict}; {@code Secure} only when the browser
 * uses HTTPS (see {@link dev.inkboard.core.web.TrustedProxies}). Never unconditionally: over plain HTTP
 * the browser would drop the cookie.
 */
public final class SessionCookie {

    public static final String NAME = "inkboard_session";

    private SessionCookie() {
    }

    /** {@code Set-Cookie} value that stores the session token. */
    public static String set(String token, boolean secure) {
        return NAME + "=" + token + "; Path=/; Max-Age=" + SessionRegistry.MAX_AGE.toSeconds()
                + "; HttpOnly; SameSite=Strict" + (secure ? "; Secure" : "");
    }

    /** {@code Set-Cookie} value that removes the cookie. */
    public static String clear(boolean secure) {
        return NAME + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict" + (secure ? "; Secure" : "");
    }
}
