package com.daquv.quviweb.agent;

import java.io.IOException;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** {@code /net-relay} — the sandbox's socket door ({@link NetRelay}), answered only on its own port ({@link NetRelayListenerConfig}). */
@Controller
public class NetRelayController {

    static final String PATH = "/net-relay";

    private final WebSocketHttpRequestHandler door;

    public NetRelayController(NetRelay relay) {
        this.door = new WebSocketHttpRequestHandler(relay, new DefaultHandshakeHandler());
        this.door.getHandshakeInterceptors().add(relay);
        this.door.start();
    }

    @GetMapping(PATH)
    public void connect(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        door.handleRequest(request, response);
    }
}
