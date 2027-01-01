package com.daquv.quviweb.agent;

import java.io.IOException;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** {@code /native/phone} — the phone app's notification link ({@link PhoneRelay}). */
@Controller
public class PhoneRelayController {

    private final WebSocketHttpRequestHandler door;

    public PhoneRelayController(PhoneRelay relay) {
        this.door = new WebSocketHttpRequestHandler(relay, new DefaultHandshakeHandler());
        this.door.getHandshakeInterceptors().add(relay);
        this.door.start();
    }

    @GetMapping("/native/phone")
    public void connect(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        door.handleRequest(request, response);
    }
}
