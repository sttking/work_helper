package com.daquv.quviweb.apps;

import java.io.IOException;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Puts the bundle headers on everything under {@code /apps-run/} before any handler runs, so no error path misses them. */
@Component
public class AppBundleHeadersFilter extends OncePerRequestFilter {

    private final Map<String, String> headers;

    public AppBundleHeadersFilter(AppsOrigin appsOrigin) {
        this.headers = AppBundleHeaders.always(appsOrigin.origin());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !RoutedPath.mayBeUnder(request, AppBundleHeaders.PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        headers.forEach(response::setHeader);
        chain.doFilter(request, response);
    }
}
