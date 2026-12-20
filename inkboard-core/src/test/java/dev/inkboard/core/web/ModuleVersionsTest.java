package dev.inkboard.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** {@link ModuleVersions}: module URLs change with the content of each module, pages get the import map. */
class ModuleVersionsTest {

    private static final String INDEX = """
            <!doctype html>
            <html lang="de">
            <head>
              <meta charset="utf-8">
              <script src="/ui/theme-init.js"></script>
              <link rel="stylesheet" href="/ui/shell.css">
              <script type="module" src="/ui/app.js"></script>
            </head>
            <body></body>
            </html>
            """;

    private static final String EDITOR = """
            <head>
              <script src="../vendor/gridstack/gridstack-all.js" defer></script>
              <script type="module" src="editor.js"></script>
            </head>
            """;

    /** A web app: path -> content. */
    private static ModuleVersions of(Map<String, String> files) {
        ContentEtags etags = ContentEtags.from(path -> files.containsKey(path)
                ? new ByteArrayInputStream(files.get(path).getBytes(StandardCharsets.UTF_8)) : null);
        return new ModuleVersions(dir -> {
            Set<String> entries = new LinkedHashSet<>();
            for (String path : files.keySet()) {
                if (path.startsWith(dir) && path.length() > dir.length()) {
                    String rest = path.substring(dir.length());
                    int slash = rest.indexOf('/');
                    entries.add(slash < 0 ? path : dir + rest.substring(0, slash + 1));
                }
            }
            return entries;
        }, etags::etag);
    }

    private static Map<String, String> webapp() {
        Map<String, String> files = new HashMap<>();
        files.put("/index.html", INDEX);
        files.put("/editor/index.html", EDITOR);
        files.put("/ui/app.js", "import './core/router.js';");
        files.put("/ui/core/router.js", "export const r = 1;");
        files.put("/ui/sections/devices.js", "export const routes = {};");
        files.put("/ui/sections/devices/playlist.js", "import { validateEntry } from '../../../editor/playlist-model.js';");
        files.put("/editor/playlist-model.js", "export function validateEntry() {}");
        files.put("/editor/editor.js", "import './playlist-model.js';");
        files.put("/ui/theme-init.js", "document.documentElement.dataset.theme = 'auto';");
        files.put("/ui/shell.css", "body {}");
        files.put("/vendor/gridstack/gridstack-all.js", "var GridStack;");
        files.put("/ui/tests/devices.test.js", "test");
        files.put("/ui/tests/run.js", "test");
        files.put("/WEB-INF/classes/x.js", "secret");
        return files;
    }

    private static String version(String content) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, ModuleVersions.VERSION_LENGTH);
    }

    @Test
    void everyModuleIsVersionedByItsContentExceptVendorTestsAndProtectedFiles() throws Exception {
        ModuleVersions modules = of(webapp());
        assertThat(modules.versionOf("/editor/playlist-model.js")).hasValue(version("export function validateEntry() {}"));
        assertThat(modules.versionOf("/ui/sections/devices/playlist.js")).isPresent();
        assertThat(modules.versionOf("/ui/theme-init.js")).isPresent();
        assertThat(modules.versionOf("/ui/shell.css")).isEmpty();
        assertThat(modules.versionOf("/vendor/gridstack/gridstack-all.js")).isEmpty();
        assertThat(modules.versionOf("/ui/tests/run.js")).isEmpty();
        assertThat(modules.versionOf("/ui/tests/devices.test.js")).isEmpty();
        assertThat(modules.versionOf("/WEB-INF/classes/x.js")).isEmpty();
        assertThat(modules.importMap())
                .contains("\"/editor/playlist-model.js\":\"/editor/playlist-model.js?v="
                        + version("export function validateEntry() {}") + "\"")
                .doesNotContain("vendor", "tests", "WEB-INF");
    }

    @Test
    void aChangedModuleGetsANewUrlAndANewBuildWhileUnchangedOnesKeepTheirs() {
        ModuleVersions before = of(webapp());
        Map<String, String> files = webapp();
        // the deploy of 2026-12-20: playlist-model.js gained an export
        files.put("/editor/playlist-model.js", "export function validateEntry() {}\nexport function more() {}");
        ModuleVersions after = of(files);
        assertThat(after.versionOf("/editor/playlist-model.js")).isNotEqualTo(before.versionOf("/editor/playlist-model.js"));
        assertThat(after.versionOf("/ui/app.js")).isEqualTo(before.versionOf("/ui/app.js"));
        assertThat(after.build()).isNotEqualTo(before.build());
        assertThat(after.scriptHash()).isNotEqualTo(before.scriptHash());
    }

    @Test
    void thePageGetsTheImportMapBeforeItsFirstScriptAndAVersionedEntryScript() throws Exception {
        ModuleVersions modules = of(webapp());
        String page = modules.page("/index.html", INDEX);
        String map = "<script type=\"importmap\">" + modules.importMap() + "</script>";
        assertThat(page).contains(map).contains("<meta name=\"inkboard-build\" content=\"" + modules.build() + "\">");
        assertThat(page.indexOf(map)).isLessThan(page.indexOf("<script src=\"/ui/theme-init.js\">"));
        assertThat(page).contains("<script type=\"module\" src=\"/ui/app.js?v=" + version("import './core/router.js';")
                + "\"></script>");
        // the classic script stays as it is
        assertThat(page).contains("<script src=\"/ui/theme-init.js\"></script>");

        String editor = modules.page("/editor/index.html", EDITOR);
        assertThat(editor).contains("src=\"editor.js?v=" + version("import './playlist-model.js';") + "\"")
                .contains("src=\"../vendor/gridstack/gridstack-all.js\" defer");
        assertThat(editor.indexOf("importmap")).isLessThan(editor.indexOf("gridstack-all.js"));
    }

    @Test
    void theCspHashIsTheHashOfTheInlineImportMap() throws Exception {
        ModuleVersions modules = of(webapp());
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(modules.importMap().getBytes(StandardCharsets.UTF_8));
        assertThat(modules.scriptHash()).isEqualTo("'sha256-" + Base64.getEncoder().encodeToString(digest) + "'");
        assertThat(SecurityHeadersFilter.policy(modules.scriptHash()))
                .startsWith("default-src 'self'; script-src 'self' " + modules.scriptHash() + "; img-src")
                .endsWith("frame-ancestors 'none'");
        assertThat(SecurityHeadersFilter.policy(null)).isEqualTo(SecurityHeadersFilter.CONTENT_SECURITY_POLICY);
    }

    @Test
    void pagesWithoutModulesStayUnchanged() {
        ModuleVersions modules = of(webapp());
        String redirect = "<head><script src=\"redirect.js\"></script></head>";
        assertThat(modules.page("/ui/index.html", redirect)).isSameAs(redirect);
    }

    @Test
    void onlyAVersionOtherThanTheCurrentOneIsStale() {
        ModuleVersions modules = of(webapp());
        String current = modules.versionOf("/editor/playlist-model.js").orElseThrow();
        assertThat(modules.staleRequest("/editor/playlist-model.js", current)).isFalse();
        assertThat(modules.staleRequest("/editor/playlist-model.js", null)).isFalse();
        assertThat(modules.staleRequest("/editor/playlist-model.js", "oldversion12")).isTrue();
        assertThat(modules.staleRequest("/editor/playlist-model.js", "")).isTrue();
        // not a module: the parameter means nothing
        assertThat(modules.staleRequest("/ui/shell.css", "whatever")).isFalse();
        assertThat(Optional.ofNullable(StaticCacheFilter.versionParameter("a=1&v=abc"))).hasValue("abc");
        assertThat(StaticCacheFilter.versionParameter("x=1")).isNull();
        assertThat(StaticCacheFilter.versionParameter(null)).isNull();
    }
}
