package com.daquv.quviweb.agent;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

/** {@code /api/voice} — the browser's live voice socket ({@link VoiceRelay}). */
@Controller
public class VoiceRelayController {

    private final WebSocketHttpRequestHandler door;

    public VoiceRelayController(VoiceRelay relay) {
        this.door = new WebSocketHttpRequestHandler(relay, new DefaultHandshakeHandler());
        this.door.getHandshakeInterceptors().add(relay);
        this.door.start();
    }

    @GetMapping(VoiceRelay.PATH)
    public void connect(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        door.handleRequest(new WithoutExtensions(request), response);
    }

    // Safari ends a compressed connection when words are followed by a sound that the container splits into several frames, as Tomcat
    // does past 8 KB. A handshake handler that picks no extension does not help: Tomcat adds its own compression to what was picked.
    private static final class WithoutExtensions extends HttpServletRequestWrapper {

        WithoutExtensions(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            return isExtensions(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return isExtensions(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        private static boolean isExtensions(String name) {
            return WebSocketHttpHeaders.SEC_WEBSOCKET_EXTENSIONS.equalsIgnoreCase(name);
        }
    }
}
