package com.daquv.quviweb.agent;

import java.io.IOException;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The two paths of {@code /api/**} that this server answers itself, ahead of the agent's: the WebSocket door
 * ({@link StreamRelay}) and the choice of how the screen carries its streams.
 */
@Controller
public class StreamRelayController {

    private final StreamTransportSettings transport;
    private final WebSocketHttpRequestHandler door;

    public StreamRelayController(StreamTransportSettings transport, StreamRelay relay) {
        this.transport = transport;
        this.door = new WebSocketHttpRequestHandler(relay, new DefaultHandshakeHandler());
        this.door.start();
    }

    @GetMapping("/api/ws")
    public void connect(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        if (!transport.socketAllowed()) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        door.handleRequest(request, response);
    }

    @GetMapping("/api/ws/config")
    public ResponseEntity<Map<String, String>> config() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("transport", transport.mode()));
    }
}
