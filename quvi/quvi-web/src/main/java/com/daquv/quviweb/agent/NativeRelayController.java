package com.daquv.quviweb.agent;

import java.io.IOException;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** {@code /native/relay} — the desktop app's socket door ({@link NativeRelay}). */
@Controller
public class NativeRelayController {

    private final WebSocketHttpRequestHandler door;

    public NativeRelayController(NativeRelay relay) {
        this.door = new WebSocketHttpRequestHandler(relay, new DefaultHandshakeHandler());
        this.door.getHandshakeInterceptors().add(relay);
        this.door.start();
    }

    @GetMapping("/native/relay")
    public void connect(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        door.handleRequest(request, response);
    }
}
