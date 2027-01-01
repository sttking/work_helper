package com.daquv.quviweb.apps;

import java.io.IOException;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The console's own {@code Content-Security-Policy}, on everything except {@code /apps-run/**} and the agent's
 * {@code /api/canvas-frames/} pages. Only {@code frame-src} is open — to the console itself (the Canvas page) and the
 * bundles' origin when one is named — so a page can frame those and cannot frame anything more.
 *
 * <p>{@code img-src} names {@code blob:}: the screen shows an image it just picked from the object URL it made itself (an
 * attachment's thumbnail), and a policy without it draws that as a broken image. {@code media-src} names it for a video or
 * sound file opened in the Canvas.
 *
 * <p>A Canvas page carries its own policy from the agent: a second, console policy on it would be intersected with it and
 * stop the page's own scripts. A confined worker gets {@link ConfinedWorkers#POLICY} in place of the console's.
 */
@Component
public class ConsoleCspFilter extends OncePerRequestFilter {

    /** Where the agent hands a Canvas page to its frame; it answers with the page's own policy. */
    public static final String CANVAS_FRAME_PREFIX = "/api/canvas-frames/";

    private final String policy;

    public ConsoleCspFilter(AppsOrigin appsOrigin) {
        this.policy = policy(appsOrigin.origin());
    }

    static String policy(String appsOrigin) {
        return String.join("; ", List.of(
                "default-src 'self'",
                "script-src 'self'",
                "style-src 'self' 'unsafe-inline'",
                "img-src 'self' blob: data: https:",
                "media-src 'self' blob:",
                "font-src 'self' data:",
                "connect-src 'self'",
                "frame-ancestors 'none'",
                "frame-src 'self'" + (appsOrigin.isEmpty() ? "" : " " + appsOrigin),
                "object-src 'none'",
                "base-uri 'self'",
                "form-action 'self'"));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return RoutedPath.mayBeUnder(request, AppBundleHeaders.PATH_PREFIX) || RoutedPath.of(request).startsWith(CANVAS_FRAME_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Content-Security-Policy",
                RoutedPath.mayBeUnder(request, ConfinedWorkers.PATH_PREFIX) ? ConfinedWorkers.POLICY : policy);
        chain.doFilter(request, response);
    }
}
