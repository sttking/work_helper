package com.daquv.quviweb.agent;

import java.io.IOException;
import java.util.regex.Pattern;

import org.apache.catalina.connector.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The sandbox's remote-call door ({@code quvi.web.remote-door-port}): one more connector on a port of its own, with a filter first
 * in line that answers the remote calls' paths ({@code /remote/exec}, {@code /pull}, {@code /push}, {@code /secret},
 * {@code /remote/dirs}, {@code /remote/calls/<id>}) on that port and nothing else, and answers them on no other port (SBX-I14, RD-C2). A conversation's
 * sandbox reaches this port and no other part of this server. Port 0 or empty: no door.
 *
 * <p>Contract: the port must be of its own, apart from this server's port and the net-relay door's; a value that is not is refused at
 * start, so the door to close and the door to open are never the same.
 */
@Configuration
class RemoteDoorListenerConfig {

    private static final Logger LOG = LoggerFactory.getLogger(RemoteDoorListenerConfig.class);
    private static final int CONNECTION_TIMEOUT_MS = 60_000;

    /** The paths the door answers — what the sandbox's commands call, and only that. */
    static final Pattern DOOR_PATH = Pattern.compile("/remote/(exec|pull|push|secret|dirs|calls/[0-9a-f]{8,64})");
    /** Every path under the door's prefix — closed on any other port. */
    static final Pattern DOOR_PREFIX = Pattern.compile("/remote(/.*)?");

    static int portOf(Environment env) {
        int port = env.getProperty("quvi.web.remote-door-port", Integer.class, 0);
        if (port <= 0) {
            return 0;
        }
        if (port > 65535 || port == env.getProperty("server.port", Integer.class, 8080)
                || port == env.getProperty("quvi.web.net-relay-port", Integer.class, 0)) {
            throw new IllegalStateException("QUVI_WEB_REMOTE_DOOR_PORT must be a port of its own, apart from this server's port and the"
                    + " net-relay door's");
        }
        return port;
    }

    @Bean
    static WebServerFactoryCustomizer<TomcatServletWebServerFactory> remoteDoorConnector(Environment env) {
        int port = portOf(env);
        return factory -> {
            if (port > 0) {
                Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
                connector.setPort(port);
                connector.setProperty("connectionTimeout", String.valueOf(CONNECTION_TIMEOUT_MS));
                factory.addAdditionalTomcatConnectors(connector);
                LOG.info("the sandbox's remote-call door listens on its own port {}", port);
            }
        };
    }

    @Bean
    static FilterRegistrationBean<RemoteDoorFilter> remoteDoorFilter(Environment env) {
        FilterRegistrationBean<RemoteDoorFilter> registration = new FilterRegistrationBean<>(new RemoteDoorFilter(portOf(env)));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /**
     * The door's port answers the door's paths only, and every other port answers them not at all; with no door configured they are
     * answered nowhere. Which port a request came in on is the connection's, not a header's.
     *
     * <p>Trap: the path is read raw and as the container decoded and normalised it. The door port opens only when both are a door
     * path (the raw one alone would let {@code /remote/exec/../../api/x} through to another door); any other port closes the prefix
     * when either is under it.
     */
    static final class RemoteDoorFilter extends OncePerRequestFilter {

        private final int port;

        RemoteDoorFilter(int port) {
            this.port = port;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String raw = request.getRequestURI();
            String decoded = decodedPath(request);
            boolean open = port > 0 && request.getLocalPort() == port
                    ? DOOR_PATH.matcher(raw).matches() && DOOR_PATH.matcher(decoded).matches()
                    : !DOOR_PREFIX.matcher(raw).matches() && !DOOR_PREFIX.matcher(decoded).matches();
            if (!open) {
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            chain.doFilter(request, response);
        }

        private static String decodedPath(HttpServletRequest request) {
            String info = request.getPathInfo();
            return request.getServletPath() + (info == null ? "" : info);
        }
    }
}
