package com.daquv.quviweb.apps;

import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Serves bundle files at {@code /apps-run/<hash>/<path>}. The hash is the only access check: a bundle holds nothing
 * per person, so this controller takes no session, cookie or user — and must not start to.
 */
@RestController
public class AppBundleController {

    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final String PRODUCT_CACHE_CONTROL = "public, max-age=86400";
    private static final Map<String, MediaType> TYPES = Map.ofEntries(
            Map.entry("html", MediaType.parseMediaType("text/html;charset=UTF-8")),
            Map.entry("js", MediaType.parseMediaType("text/javascript;charset=UTF-8")),
            Map.entry("mjs", MediaType.parseMediaType("text/javascript;charset=UTF-8")),
            Map.entry("css", MediaType.parseMediaType("text/css;charset=UTF-8")),
            Map.entry("json", MediaType.APPLICATION_JSON),
            Map.entry("svg", MediaType.parseMediaType("image/svg+xml")),
            Map.entry("png", MediaType.IMAGE_PNG),
            Map.entry("woff2", MediaType.parseMediaType("font/woff2")),
            Map.entry("txt", MediaType.parseMediaType("text/plain;charset=UTF-8")));

    // Lookup is by exact key in the bundle's own map, so there is no file system to walk out of. Whichever side a bundle
    // came from, the headers are the filter's — nothing the agent sent is passed on.
    private final AppBundleStore store;
    private final ProductFonts fonts;
    private final PageReader reader;

    public AppBundleController(AppBundleStore store, ProductFonts fonts, PageReader reader) {
        this.store = store;
        this.fonts = fonts;
        this.reader = reader;
    }

    @GetMapping(AppBundleHeaders.PATH_PREFIX + "**")
    public ResponseEntity<byte[]> serve(HttpServletRequest request) {
        String rest = RoutedPath.of(request).substring(AppBundleHeaders.PATH_PREFIX.length());
        int slash = rest.indexOf('/');
        String hash = slash < 0 ? rest : rest.substring(0, slash);
        String requested = slash < 0 ? "" : rest.substring(slash + 1);
        String path = requested.isEmpty() ? "index.html" : requested;
        Optional<Map<String, byte[]>> bundle;
        try {
            bundle = HASH.matcher(hash).matches() ? store.files(hash) : Optional.empty();
        } catch (AgentAppsUnavailableException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
        }
        Optional<byte[]> file = bundle.map(files -> files.get(path));
        // A font and the page reader are the product's, not the bundle's — only a bundle that exists gets them, and a file of its own wins.
        boolean product = file.isEmpty() && bundle.isPresent();
        if (product) {
            file = fonts.file(path).or(() -> reader.file(path));
        }
        if (file.isEmpty()) {
            return ResponseEntity.notFound().header(HttpHeaders.CACHE_CONTROL, "no-store").build();
        }
        MediaType type = typeOf(path);
        byte[] body = MediaType.TEXT_HTML.isCompatibleWith(type) ? reader.into(file.get(), path) : file.get();
        // Not immutable: what the product adds changes with the product, the bundle's files never do.
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, product ? PRODUCT_CACHE_CONTROL : AppBundleHeaders.CACHE_CONTROL)
                .contentType(type)
                .body(body);
    }

    private static MediaType typeOf(String path) {
        int dot = path.lastIndexOf('.');
        String extension = dot < 0 ? "" : path.substring(dot + 1).toLowerCase();
        return TYPES.getOrDefault(extension, MediaType.APPLICATION_OCTET_STREAM);
    }
}
