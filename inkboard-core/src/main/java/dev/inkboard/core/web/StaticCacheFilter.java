package dev.inkboard.core.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletMapping;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import jakarta.servlet.http.MappingMatch;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

/**
 * Caching of the static web-app files (everything Tomcat's {@code DefaultServlet} serves: the admin UI ({@code index.html}, {@code ui/}),
 * {@code lib/}, {@code messages/}, {@code editor/}, {@code pwa/}, {@code vendor/}, icons, the manifest).
 *
 * <p>Tomcat's own validators are useless here: the WAR is built reproducibly, so every file has the mtime
 * 1980-02-01, which Tomcat sends as {@code Last-Modified} (browsers then cache heuristically for years without
 * asking) and uses in its weak ETag {@code W/"<length>-<mtime>"} (a changed file of the same length would even be
 * answered with 304). So, for these files only:
 * <ul>
 *   <li>{@code Cache-Control: no-cache}: browsers may keep a copy but must revalidate it on every use. That is not
 *       enough for ES modules (Safari reused a stale module across a deploy), so module URLs are additionally
 *       content-versioned ({@link ModuleVersions}): the HTML pages are served with an import map and versioned module
 *       scripts, and a module requested with a version that is not the current one gets 404 ({@code no-store});</li>
 *   <li>an ETag from the SHA-256 of the content ({@link ContentEtags}); a matching {@code If-None-Match}
 *       is answered with 304 here, without the servlet;</li>
 *   <li>HTTP compression (the connector's {@code compression="on"} in {@code conf/server.xml}): Tomcat never
 *       compresses a response with a strong ETag ({@code CompressionConfig.useCompression}), because the gzip bytes
 *       are a different representation. So for the compressible types ({@link #COMPRESSIBLE}, the connector's
 *       {@code compressibleMimeType} list) and a request that accepts gzip, the same hash is sent as a weak ETag
 *       {@code W/"…"} (RFC 9110 8.8.3: weak validators may stand for several encodings of the same content;
 *       {@code If-None-Match} compares weakly), every compressible response carries {@code Vary: Accept-Encoding},
 *       and a {@code Range} is ignored (the whole file is a valid answer; ranges of a gzip stream would be
 *       ambiguous). Other files and clients without gzip keep the strong ETag and range support;</li>
 *   <li>Tomcat's {@code Last-Modified} and ETag are dropped, and the conditional request headers are hidden from
 *       the servlet, so it never answers 304/412 by the meaningless mtime or its weak ETag. A {@code Range} with an
 *       {@code If-Range} that does not name the current ETag gets the whole file.</li>
 * </ul>
 * Only GET and HEAD of files that exist in the web app are touched. The API, health and the Kindle image keep their
 * own headers.
 */
@WebFilter(filterName = "inkboard-static-cache", urlPatterns = "/*")
public class StaticCacheFilter implements Filter {

    static final String CACHE_CONTROL = "no-cache";

    /**
     * Media types the connector compresses; keep in sync with {@code compressibleMimeType} in
     * {@code inkboard-app/src/main/tomee/conf/server.xml} and in the tests' embedded container.
     */
    public static final List<String> COMPRESSIBLE = List.of("text/html", "text/css", "text/javascript",
            "application/javascript", "application/json", "application/manifest+json", "image/svg+xml",
            "text/plain");

    private static final Set<String> CONDITIONAL = Set.of("if-none-match", "if-modified-since", "if-match",
            "if-unmodified-since", "if-range");

    private ContentEtags etags;
    private ModuleVersions modules;
    private Function<String, InputStream> open;
    private final ConcurrentMap<String, Optional<byte[]>> pages = new ConcurrentHashMap<>();

    @Override
    public void init(FilterConfig config) {
        ServletContext context = config.getServletContext();
        open = context::getResourceAsStream;
        etags = new ContentEtags(context::getResourceAsStream);
        modules = new ModuleVersions(context::getResourcePaths, etags::etag);
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        if (!(req instanceof HttpServletRequest request) || !(res instanceof HttpServletResponse response)
                || !servedByDefaultServlet(request)) {
            chain.doFilter(req, res);
            return;
        }
        String method = request.getMethod();
        String path = resourcePath(request);
        Optional<String> etag = ("GET".equals(method) || "HEAD".equals(method)) && path != null
                ? etags.etag(path) : Optional.empty();
        if (etag.isEmpty()) {
            // not a file of the web app (404, a redirect to a directory, or a filter further down the chain answers,
            // e.g. TomEE's MicroProfile Health on /health): not ours
            chain.doFilter(req, res);
            return;
        }
        if (modules.staleRequest(path, versionParameter(request.getQueryString()))) {
            // a module URL of an older release: never serve the new content under it (see ModuleVersions)
            response.setHeader("Cache-Control", "no-store");
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        boolean compressible = compressible(request.getServletContext().getMimeType(path));
        boolean gzip = compressible && acceptsGzip(request.getHeaders("Accept-Encoding"));
        Optional<byte[]> page = path.endsWith(".html") ? page(path) : Optional.empty();
        if (page.isPresent()) {
            servePage(request, response, page.get(), gzip);
            return;
        }
        String tag = gzip ? "W/" + etag.get() : etag.get();
        response.setHeader("Cache-Control", CACHE_CONTROL);
        response.setHeader("ETag", tag);
        if (compressible) {
            response.setHeader("Vary", "accept-encoding");
        }
        if (ContentEtags.noneMatchHits(request.getHeader("If-None-Match"), etag.get())) {
            response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
            return;
        }
        String ifRange = request.getHeader("If-Range");
        boolean dropRange = gzip || (ifRange != null && !ifRange.trim().equals(etag.get()));
        chain.doFilter(new WithoutConditionals(request, dropRange), new WithoutTomcatValidators(response));
    }

    /** The page at {@code path} with versioned modules, empty when it loads no module (served as the file is). */
    private Optional<byte[]> page(String path) {
        return pages.computeIfAbsent(path, p -> {
            try (InputStream in = open.apply(p)) {
                if (in == null) {
                    return Optional.empty();
                }
                String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                String served = modules.page(p, html);
                return served.equals(html) ? Optional.empty() : Optional.of(served.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                return Optional.empty();
            }
        });
    }

    /**
     * Writes a page with versioned modules: the same validators and caching as the files (ETag of the bytes sent,
     * weak when the connector may compress), the security headers with the import map's hash in the CSP, and the
     * build id for the client's "new version" check.
     */
    private void servePage(HttpServletRequest request, HttpServletResponse response, byte[] body, boolean gzip)
            throws IOException {
        String strong = ContentEtags.of(body);
        SecurityHeadersFilter.apply(response, modules.scriptHash());
        response.setHeader("Cache-Control", CACHE_CONTROL);
        response.setHeader("ETag", gzip ? "W/" + strong : strong);
        response.setHeader("Vary", "accept-encoding");
        response.setHeader(ModuleVersions.BUILD_HEADER, modules.build());
        if (ContentEtags.noneMatchHits(request.getHeader("If-None-Match"), strong)) {
            response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
            return;
        }
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("text/html;charset=UTF-8");
        response.setContentLength(body.length);
        if (!"HEAD".equals(request.getMethod())) {
            response.getOutputStream().write(body);
        }
    }

    /** The value of the first {@code v} parameter of a query string, null without one. */
    static String versionParameter(String query) {
        if (query == null) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String name = eq < 0 ? pair : pair.substring(0, eq);
            if (ModuleVersions.VERSION_PARAMETER.equals(name)) {
                return eq < 0 ? "" : java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    /** Is the media type (parameters ignored) one the connector compresses? */
    static boolean compressible(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        int semicolon = mimeType.indexOf(';');
        String bare = (semicolon < 0 ? mimeType : mimeType.substring(0, semicolon)).trim().toLowerCase(Locale.ROOT);
        return COMPRESSIBLE.contains(bare);
    }

    /**
     * Does an {@code Accept-Encoding} accept gzip with a q-value above 0? The same test as Tomcat's
     * {@code CompressionConfig} (only an explicit {@code gzip} counts, {@code *} does not), so the weak ETag goes
     * exactly with the responses Tomcat compresses.
     */
    static boolean acceptsGzip(Enumeration<String> values) {
        if (values == null) {
            return false;
        }
        for (String value : Collections.list(values)) {
            for (String part : value.split(",")) {
                String[] tokens = part.split(";");
                if (!tokens[0].trim().equalsIgnoreCase("gzip")) {
                    continue;
                }
                double q = 1;
                for (int i = 1; i < tokens.length; i++) {
                    String param = tokens[i].trim().toLowerCase(Locale.ROOT);
                    if (param.startsWith("q=")) {
                        try {
                            q = Double.parseDouble(param.substring(2).trim());
                        } catch (NumberFormatException e) {
                            q = 0;
                        }
                    }
                }
                return q > 0;
            }
        }
        return false;
    }

    /** Tomcat's {@code DefaultServlet} (servlet name {@code default}, mapped to {@code /}). */
    static boolean servedByDefaultServlet(HttpServletRequest request) {
        HttpServletMapping mapping = request.getHttpServletMapping();
        return mapping != null
                && (mapping.getMappingMatch() == MappingMatch.DEFAULT || "default".equals(mapping.getServletName()));
    }

    /**
     * The file the request names, null for protected or odd paths. For a welcome file Tomcat's mapper already put
     * the file into the servlet path ({@code /} → {@code /index.html}); a directory path is completed the same way.
     */
    static String resourcePath(HttpServletRequest request) {
        String path = request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
        if (path.isEmpty() || path.charAt(0) != '/') {
            return null;
        }
        String upper = path.toUpperCase(Locale.ROOT);
        if (upper.startsWith("/WEB-INF") || upper.startsWith("/META-INF") || path.contains("..")
                || path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0) {
            return null;
        }
        return path.endsWith("/") ? path + "index.html" : path;
    }

    /** Hides the conditional headers (and, when its {@code If-Range} is stale, the range) from the servlet. */
    private static final class WithoutConditionals extends HttpServletRequestWrapper {

        private final boolean dropRange;

        WithoutConditionals(HttpServletRequest request, boolean dropRange) {
            super(request);
            this.dropRange = dropRange;
        }

        private boolean hidden(String name) {
            String lower = name.toLowerCase(Locale.ROOT);
            return CONDITIONAL.contains(lower) || (dropRange && lower.equals("range"));
        }

        @Override
        public String getHeader(String name) {
            return hidden(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return hidden(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public long getDateHeader(String name) {
            return hidden(name) ? -1 : super.getDateHeader(name);
        }

        @Override
        public int getIntHeader(String name) {
            return hidden(name) ? -1 : super.getIntHeader(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> names = Collections.list(super.getHeaderNames());
            names.removeIf(this::hidden);
            return Collections.enumeration(names);
        }
    }

    /** Drops the {@code ETag} and {@code Last-Modified} Tomcat sets; ours was set on the wrapped response before. */
    private static final class WithoutTomcatValidators extends HttpServletResponseWrapper {

        WithoutTomcatValidators(HttpServletResponse response) {
            super(response);
        }

        private static boolean dropped(String name) {
            return "etag".equalsIgnoreCase(name) || "last-modified".equalsIgnoreCase(name);
        }

        @Override
        public void setHeader(String name, String value) {
            if (!dropped(name)) {
                super.setHeader(name, value);
            }
        }

        @Override
        public void addHeader(String name, String value) {
            if (!dropped(name)) {
                super.addHeader(name, value);
            }
        }

        @Override
        public void setDateHeader(String name, long date) {
            if (!dropped(name)) {
                super.setDateHeader(name, date);
            }
        }

        @Override
        public void addDateHeader(String name, long date) {
            if (!dropped(name)) {
                super.addDateHeader(name, date);
            }
        }
    }
}
