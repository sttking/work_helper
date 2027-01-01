package com.daquv.quviweb.apps;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Response headers of {@code /apps-run/**}. The first {@code Content-Security-Policy} directive, {@code sandbox
 * allow-scripts}, is what isolates an app: it gets an opaque origin even when opened directly, and
 * {@code allow-same-origin} must never appear.
 */
public final class AppBundleHeaders {

    public static final String PATH_PREFIX = "/apps-run/";

    /** Order is the order on the wire. The last directive, the framer, is {@code frame-ancestors}. */
    private static final List<String> CSP_BASE = List.of(
            "sandbox allow-scripts",
            "default-src 'none'",
            "script-src 'self'",
            "style-src 'self' 'unsafe-inline'",
            "img-src 'self' data:",
            "font-src 'self'",
            "connect-src 'none'",
            "frame-src 'none'",
            "worker-src 'none'",
            "form-action 'none'",
            "base-uri 'none'");

    public static final String CACHE_CONTROL = "public, max-age=31536000, immutable";

    /** Header name to value, set on every response under the prefix — errors included — when the console's own origin serves bundles. */
    public static final Map<String, String> ALWAYS = always("");

    /**
     * {@code appsOrigin} is {@link AppsOrigin#origin()}. Named, the console is a different origin from the one answering,
     * and the server does not know the console's address — it is the deployment's, behind whatever proxy — so any page may
     * frame the bundle. That opens nothing: the address is a content hash, reads no session and sets no cookie.
     */
    public static Map<String, String> always(String appsOrigin) {
        return Map.of(
                "Content-Security-Policy", String.join("; ", csp(appsOrigin)),
                "Permissions-Policy", "camera=(), microphone=(), geolocation=(), clipboard-read=(), payment=(), usb=()",
                "Referrer-Policy", "no-referrer",
                "X-Content-Type-Options", "nosniff",
                // A sandboxed document's origin is null, so its module scripts are fetched cross-origin and need this.
                "Access-Control-Allow-Origin", "*");
    }

    private static List<String> csp(String appsOrigin) {
        return Stream.concat(CSP_BASE.stream(), Stream.of(framers(appsOrigin))).toList();
    }

    private static String framers(String appsOrigin) {
        return appsOrigin.isEmpty() ? "frame-ancestors 'self'" : "frame-ancestors *";
    }

    private AppBundleHeaders() {
    }
}
