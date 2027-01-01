package com.daquv.quviweb.requestid;

import java.io.IOException;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Gives each request its ID: on the log lines of the request's thread, in the {@code X-Request-Id} response header and in the
 * error bodies this server writes. The calls to quvi-data carry it too, so both servers' lines hold one ID.
 *
 * <p>An {@code X-Request-Id} on the request is not read: this server has no setting that names the proxies it may trust, and a
 * caller's own value would land on log lines as another request's ID.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";

    /** The MDC key the log patterns print, and the request attribute the error dispatch reads. */
    static final String KEY = "requestId";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = of(request);
        MDC.put(KEY, id);
        response.setHeader(HEADER, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(KEY);
        }
    }

    /** This request's ID; a request this filter did not see gets one on the spot. */
    public static String of(HttpServletRequest request) {
        if (request.getAttribute(KEY) instanceof String id) {
            return id;
        }
        String id = UUID.randomUUID().toString();
        request.setAttribute(KEY, id);
        return id;
    }
}
