package com.daquv.quviagent.nativeapp;

import java.util.Map;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

import com.daquv.quviagent.coordination.InstanceKey;
import com.daquv.quviagent.license.LicensedSockets;
import com.daquv.quviagent.nativeapp.NetRelayAdmission.Answer;

import jakarta.servlet.http.HttpServletRequest;

/** Opens {@code /net-relay} only to a connection {@link NetRelayAdmission} lets through; a refusal is its status with one line of text. */
@Configuration
@EnableWebSocket
class NetRelayConfig implements WebSocketConfigurer {

    private final NetRelaySocket socket;
    private final HandshakeInterceptor gate;
    private final HandshakeInterceptor peerGate;
    private final LicensedSockets licensed;

    NetRelayConfig(NetRelaySocket socket, NetRelayAdmission admission, InstanceKey key, LicensedSockets licensed) {
        this.socket = socket;
        this.licensed = licensed;
        this.gate = new Gate(admission);
        this.peerGate = new PeerGate(key);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Reached by quring-web, which carries the sandbox's own headers; the token, not an origin, is what says who asks.
        registry.addHandler(licensed.over(socket), NetRelaySocket.PATH).addInterceptors(gate).setAllowedOriginPatterns("*");
        registry.addHandler(licensed.over(socket), NetRelaySocket.PEER_PATH).addInterceptors(peerGate).setAllowedOriginPatterns("*");
    }

    /** Only the other instance, which holds the deployment's instance key. */
    static final class PeerGate implements HandshakeInterceptor {
        private final InstanceKey key;

        PeerGate(InstanceKey key) {
            this.key = key;
        }

        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                       Map<String, Object> attributes) {
            if (!key.matches(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))) {
                response.setStatusCode(key.isSet() ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND);
                return false;
            }
            attributes.put(NetRelaySocket.PEER, true);
            return true;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Exception exception) {
        }
    }

    static final class Gate implements HandshakeInterceptor {
        private final NetRelayAdmission admission;

        Gate(NetRelayAdmission admission) {
            this.admission = admission;
        }

        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                       Map<String, Object> attributes) {
            if (!(request instanceof ServletServerHttpRequest servlet)) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            HttpServletRequest http = servlet.getServletRequest();
            Answer answer = admission.admit(http.getHeader("Authorization"), http.getParameter("host"), http.getParameter("port"));
            if (answer.refused() != null) {
                response.setStatusCode(answer.refused().status());
                try {
                    response.getHeaders().add("Content-Type", "text/plain; charset=utf-8");
                    response.getBody().write((answer.refused().line() + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } catch (java.io.IOException e) {
                    // The status is what matters.
                }
                return false;
            }
            attributes.put(NetRelaySocket.ADMITTED, answer.admitted());
            return true;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Exception exception) {
        }
    }
}
