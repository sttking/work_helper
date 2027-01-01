package com.daquv.quviweb.agent;

import java.io.IOException;

import org.apache.catalina.connector.Connector;
import org.slf4j.Logger;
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
 * The sandbox's door ({@code quvi.web.net-relay-port}): one more connector on a port of its own, with a filter first in line that
 * answers {@code /net-relay} on that port and nothing else, and answers it on no other port. A conversation's sandbox reaches this
 * port and no other part of this server, so the console and the agent's API stay outside its wall (SBX-I14). Port 0 or empty: no door.
 *
 * <p>Contract: the port must be of its own, apart from this server's port; a value that is not is refused at start, so the door to
 * close and the door to open are never the same.
 */
@Configuration
class NetRelayListenerConfig {

    private static final Logger LOG = org.slf4j.LoggerFactory.getLogger(NetRelayListenerConfig.class);
    private static final int CONNECTION_TIMEOUT_MS = 60_000;

    static int portOf(Environment env) {
        int port = env.getProperty("quvi.web.net-relay-port", Integer.class, 0);
        if (port <= 0) {
            return 0;
        }
        if (port > 65535 || port == env.getProperty("server.port", Integer.class, 8080)) {
            throw new IllegalStateException("QUVI_WEB_NET_RELAY_PORT must be a port of its own, apart from this server's port");
        }
        return port;
    }

    @Bean
    static WebServerFactoryCustomizer<TomcatServletWebServerFactory> netRelayListenerConnector(Environment env) {
        int port = portOf(env);
        return factory -> {
            if (port > 0) {
                Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
                connector.setPort(port);
                connector.setProperty("connectionTimeout", String.valueOf(CONNECTION_TIMEOUT_MS));
                factory.addAdditionalTomcatConnectors(connector);
                LOG.info("the sandbox's net-relay door listens on its own port {}", port);
            }
        };
    }

    @Bean
    static FilterRegistrationBean<NetRelayDoorFilter> netRelayDoorFilter(Environment env) {
        FilterRegistrationBean<NetRelayDoorFilter> registration = new FilterRegistrationBean<>(new NetRelayDoorFilter(portOf(env)));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /**
     * The net-relay port answers the door's path only, and every other port answers it not at all; with no door configured it is
     * answered nowhere. Which port a request came in on is the connection's, not a header's.
     *
     * <p>Trap: the path is read raw and as the container decoded and normalised it. The door port opens only when both are the
     * door's path (the raw one alone would let {@code /net-relay/../api/x} through to another door); any other port closes the door
     * when either is.
     */
    static final class NetRelayDoorFilter extends OncePerRequestFilter {

        private final int port;

        NetRelayDoorFilter(int port) {
            this.port = port;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            boolean raw = NetRelayController.PATH.equals(request.getRequestURI());
            boolean decoded = NetRelayController.PATH.equals(decodedPath(request));
            boolean open = port > 0 && request.getLocalPort() == port ? raw && decoded : !raw && !decoded;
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
