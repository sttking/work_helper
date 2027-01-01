package com.daquv.quviagent.nativeapp;

import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.issuer.SiteOrigin;
import com.daquv.quviagent.license.LicensedSockets;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Opens {@code /native/relay} only to the desktop app: the call must name this site's own origin and carry a live sign-in
 * cookie of an account that can sign in; anything else is refused before the upgrade (403, 401).
 */
@Configuration
@EnableWebSocket
class NativeRelayConfig implements WebSocketConfigurer {

    private final NativeRelaySocket socket;
    private final HandshakeInterceptor gate;
    private final LicensedSockets licensed;

    NativeRelayConfig(NativeRelaySocket socket, LoginSessions sessions, Accounts accounts, IssuerSettings settings,
                      LicensedSockets licensed) {
        this.socket = socket;
        this.licensed = licensed;
        this.gate = new Gate(sessions, accounts, settings);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // The origin is judged by the gate below against the public address, not against this agent's own host.
        registry.addHandler(licensed.over(socket), NativeRelaySocket.PATH).addInterceptors(gate).setAllowedOriginPatterns("*");
    }

    static final class Gate implements HandshakeInterceptor {
        private final LoginSessions sessions;
        private final Accounts accounts;
        private final IssuerSettings settings;

        Gate(LoginSessions sessions, Accounts accounts, IssuerSettings settings) {
            this.sessions = sessions;
            this.accounts = accounts;
            this.settings = settings;
        }

        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                       Map<String, Object> attributes) {
            if (!(request instanceof ServletServerHttpRequest servlet)) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            HttpServletRequest http = servlet.getServletRequest();
            String origin = http.getHeader("Origin");
            if (origin == null || !SiteOrigin.same(settings, origin)) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            String cookie = loginCookie(http);
            Optional<String> userId = sessions.peek(cookie).filter(id -> accounts.usable(id).isPresent());
            if (userId.isEmpty()) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            attributes.put(NativeRelaySocket.USER, userId.get());
            attributes.put(NativeRelaySocket.COOKIE, cookie);
            return true;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Exception exception) {
        }

        private static String loginCookie(HttpServletRequest http) {
            Cookie[] cookies = http.getCookies();
            if (cookies != null) {
                for (Cookie c : cookies) {
                    if (AuthCookies.LOGIN.equals(c.getName())) {
                        return c.getValue();
                    }
                }
            }
            return null;
        }
    }
}
