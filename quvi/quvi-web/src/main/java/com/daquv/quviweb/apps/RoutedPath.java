package com.daquv.quviweb.apps;

import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The path of a request as the server reads it, for a filter that decides by path.
 *
 * <p>trap: {@code getRequestURI()} is what the caller typed. Handlers are matched on the decoded path without its path
 * parameters, so a filter that compares the typed text can be passed by another spelling of the same address.
 */
final class RoutedPath {

    private RoutedPath() {
    }

    /** The path Spring MVC matches handlers on: every segment decoded once, path parameters left out. */
    static String of(HttpServletRequest request) {
        PathContainer path = RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication();
        StringBuilder out = new StringBuilder();
        for (PathContainer.Element element : path.elements()) {
            out.append(element instanceof PathContainer.PathSegment segment ? segment.valueToMatch() : element.value());
        }
        return out.toString();
    }

    /** The path the servlet container mapped: decoded, and with doubled slashes and dot segments resolved, which {@link #of} keeps. */
    static String byContainer(HttpServletRequest request) {
        String info = request.getPathInfo();
        return request.getServletPath() + (info == null ? "" : info);
    }

    /** Whether either reading of the path lies under the prefix. */
    static boolean mayBeUnder(HttpServletRequest request, String prefix) {
        return of(request).startsWith(prefix) || byContainer(request).startsWith(prefix);
    }
}
