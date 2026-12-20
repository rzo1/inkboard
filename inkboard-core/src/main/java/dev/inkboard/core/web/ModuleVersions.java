package dev.inkboard.core.web;

import jakarta.json.Json;
import jakarta.json.JsonObjectBuilder;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Collections;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Content-versioned URLs for the ES modules of the web app (production bug 2026-12-20: after a deploy Safari kept
 * running a stale copy of {@code editor/playlist-model.js} from its module cache, although the file is served with
 * {@code Cache-Control: no-cache} and a strong ETag; the new {@code sections/devices/playlist.js} then failed with
 * "Importing binding name 'validateEntry' is not found").
 *
 * <p>Each module gets a version: the first {@value #VERSION_LENGTH} characters of the base64url SHA-256 of its content.
 * Every HTML page of the web app that loads a module script is served with
 * <ul>
 *   <li>an inline import map that maps each module path to {@code <path>?v=<version>}. Import maps also apply to the
 *       relative and the dynamic imports inside the modules (the specifier is resolved to a URL first, the URL-like
 *       keys are matched against it), so the whole module graph of a page is loaded under URLs that change whenever
 *       a file's content changes. A browser cannot reuse a stale module across a deploy, because the URL is new;</li>
 *   <li>the {@code src} of its {@code <script type="module">} versioned the same way (an entry script is not
 *       resolved through the import map);</li>
 *   <li>{@code <meta name="inkboard-build">} with the {@link #build() build id} (a hash of the import map), which the
 *       client compares with the {@link #BUILD_HEADER} of a fresh request to tell a new release from a network
 *       failure when a module cannot be loaded.</li>
 * </ul>
 * The CSP allows the inline import map by its hash ({@link #scriptHash()}); the page still runs no inline script.
 * The files themselves stay where they are ({@code no-cache}, strong ETag); without a {@code v} parameter (the
 * mock-mode checks, the service worker's precache) they are served as before.
 *
 * <p>Pure: the files come from a lister and an opener (the servlet context in production, maps in tests). The WAR is
 * immutable at runtime, so everything is computed once.
 */
public final class ModuleVersions {

    /** Response header with the build id on the HTML pages (compared by the client, ui/core/section-css.js). */
    public static final String BUILD_HEADER = "X-Inkboard-Build";
    static final String VERSION_PARAMETER = "v";
    static final int VERSION_LENGTH = 12;

    private static final Pattern FIRST_SCRIPT = Pattern.compile("<script\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MODULE_SCRIPT = Pattern.compile("<script\\b[^>]*\\btype\\s*=\\s*\"module\"[^>]*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SRC = Pattern.compile("(\\bsrc\\s*=\\s*\")([^\"]*)(\")", Pattern.CASE_INSENSITIVE);

    private final Map<String, String> versions;
    private final String importMap;
    private final String scriptHash;
    private final String build;

    /**
     * @param list    the entries of a directory of the web app ({@code ServletContext.getResourcePaths}: paths
     *                starting with "/", directories ending with "/"), or null/empty
     * @param etagOf  the strong ETag ({@code "<base64url(SHA-256)>"}) of a file, empty if there is no such file
     */
    public ModuleVersions(Function<String, Set<String>> list, Function<String, Optional<String>> etagOf) {
        Map<String, String> found = new TreeMap<>();
        Deque<String> dirs = new ArrayDeque<>();
        dirs.push("/");
        while (!dirs.isEmpty()) {
            Set<String> entries = list.apply(dirs.pop());
            for (String entry : entries == null ? Set.<String>of() : entries) {
                if (entry.endsWith("/")) {
                    if (!excludedDirectory(entry)) {
                        dirs.push(entry);
                    }
                } else if (module(entry)) {
                    etagOf.apply(entry).ifPresent(etag -> found.put(entry, version(etag)));
                }
            }
        }
        versions = Collections.unmodifiableMap(found);
        JsonObjectBuilder imports = Json.createObjectBuilder();
        found.forEach((path, version) -> imports.add(path, versioned(path, version)));
        importMap = Json.createObjectBuilder().add("imports", imports).build().toString();
        byte[] digest = sha256(importMap.getBytes(StandardCharsets.UTF_8));
        scriptHash = "'sha256-" + Base64.getEncoder().encodeToString(digest) + "'";
        build = Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, VERSION_LENGTH);
    }

    private static boolean excludedDirectory(String dir) {
        String upper = dir.toUpperCase(Locale.ROOT);
        // classic vendor scripts are no modules; test pages load their modules unversioned (dev only)
        return upper.startsWith("/WEB-INF/") || upper.startsWith("/META-INF/") || dir.startsWith("/vendor/")
                || dir.endsWith("/tests/");
    }

    private static boolean module(String path) {
        return (path.endsWith(".js") || path.endsWith(".mjs")) && !path.endsWith(".test.js");
    }

    private static String version(String etag) {
        String opaque = etag.startsWith("W/") ? etag.substring(2) : etag;
        String bare = opaque.replace("\"", "");
        return bare.length() > VERSION_LENGTH ? bare.substring(0, VERSION_LENGTH) : bare;
    }

    private static String versioned(String path, String version) {
        return path + "?" + VERSION_PARAMETER + "=" + version;
    }

    /** The version of a module, empty if the path is no versioned module. */
    public Optional<String> versionOf(String path) {
        return Optional.ofNullable(versions.get(path));
    }

    /**
     * Does a request for {@code path} name a version that is not the current one? Such a URL comes from a page of an
     * older release (an open tab across a deploy): it is answered with 404, so the page reports "new version" and
     * reloads instead of mixing modules of two releases. No version parameter: never stale.
     */
    public boolean staleRequest(String path, String requestedVersion) {
        if (requestedVersion == null) {
            return false;
        }
        String current = versions.get(path);
        return current != null && !current.equals(requestedVersion);
    }

    /** The import map (JSON) inlined into the pages. */
    public String importMap() {
        return importMap;
    }

    /** The CSP source of the inline import map ({@code 'sha256-…'}). */
    public String scriptHash() {
        return scriptHash;
    }

    /** Id of this set of module versions (changes with any module). */
    public String build() {
        return build;
    }

    /**
     * The page at {@code htmlPath} as served: with the import map and build id before its first script and its module
     * scripts versioned. Pages without a module script are returned unchanged.
     */
    public String page(String htmlPath, String html) {
        if (!MODULE_SCRIPT.matcher(html).find()) {
            return html;
        }
        StringBuilder out = new StringBuilder(html.length() + importMap.length() + 200);
        Matcher scripts = MODULE_SCRIPT.matcher(html);
        int last = 0;
        while (scripts.find()) {
            out.append(html, last, scripts.start()).append(versionSrc(htmlPath, scripts.group()));
            last = scripts.end();
        }
        out.append(html, last, html.length());
        Matcher first = FIRST_SCRIPT.matcher(out);
        int at = first.find() ? first.start() : out.length();
        out.insert(at, "<meta name=\"inkboard-build\" content=\"" + build + "\">\n  <script type=\"importmap\">"
                + importMap + "</script>\n  ");
        return out.toString();
    }

    private String versionSrc(String htmlPath, String tag) {
        Matcher src = SRC.matcher(tag);
        if (!src.find()) {
            return tag;
        }
        String value = src.group(2);
        if (value.contains("?") || value.contains("#") || value.contains("//") || value.contains("..\\")) {
            return tag;
        }
        String resolved;
        try {
            resolved = URI.create(htmlPath).resolve(value).normalize().getPath();
        } catch (IllegalArgumentException e) {
            return tag;
        }
        String version = resolved == null ? null : versions.get(resolved);
        if (version == null) {
            return tag;
        }
        return tag.substring(0, src.start(2)) + value + "?" + VERSION_PARAMETER + "=" + version
                + tag.substring(src.end(2));
    }

    private static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is mandatory in every JDK", e);
        }
    }
}
