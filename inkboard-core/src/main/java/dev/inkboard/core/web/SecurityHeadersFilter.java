package dev.inkboard.core.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * Security headers on every response of the web application (static PWA files, API, health):
 * no MIME sniffing, no framing, no referrer, and a content security policy that only allows the
 * application's own scripts, styles and images (the PWA has no inline scripts; the inline import map of a page is
 * allowed by its hash, see {@link ModuleVersions}).
 */
@WebFilter(filterName = "inkboard-security-headers", urlPatterns = "/*")
public class SecurityHeadersFilter implements Filter {

    static final String CONTENT_SECURITY_POLICY = "default-src 'self'; img-src 'self' data: blob:; "
            + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'";

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (response instanceof HttpServletResponse http) {
            apply(http, null);
        }
        chain.doFilter(request, response);
    }

    /**
     * Sets the security headers. {@code scriptSource}: one more allowed script source (the hash of a page's inline
     * import map, {@link ModuleVersions#scriptHash()}), or null. Used by {@link StaticCacheFilter} for the pages it
     * writes itself (the filter order of annotated filters is not defined, so it does not rely on this filter).
     */
    static void apply(HttpServletResponse http, String scriptSource) {
        http.setHeader("X-Content-Type-Options", "nosniff");
        http.setHeader("X-Frame-Options", "DENY");
        http.setHeader("Referrer-Policy", "no-referrer");
        http.setHeader("Content-Security-Policy", policy(scriptSource));
    }

    /** The CSP, with {@code script-src 'self' <scriptSource>} when a source is given. */
    static String policy(String scriptSource) {
        if (scriptSource == null || scriptSource.isBlank()) {
            return CONTENT_SECURITY_POLICY;
        }
        return CONTENT_SECURITY_POLICY.replaceFirst("default-src 'self'; ",
                java.util.regex.Matcher.quoteReplacement("default-src 'self'; script-src 'self' " + scriptSource + "; "));
    }
}
