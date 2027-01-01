package com.daquv.quviagent.stream;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import com.daquv.quviagent.license.LicensedSockets;

@Configuration
@EnableWebSocket
class StreamSocketConfig implements WebSocketConfigurer {

    private final StreamSocket socket;
    private final LicensedSockets licensed;

    StreamSocketConfig(StreamSocket socket, LicensedSockets licensed) {
        this.socket = socket;
        this.licensed = licensed;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // The agent is reached by quring-web, which sends no Origin; a browser reaching it directly must be on its own origin.
        registry.addHandler(licensed.over(socket), StreamSocket.PATH);
    }
}
