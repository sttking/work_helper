package com.daquv.quviweb.agent;

import java.util.Map;

import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The browser's live voice socket, handed to the agent's. A browser cannot put a header on a socket, so nothing is judged here:
 * the first frame names the person's access token and the agent judges that, as on the conversation stream's socket.
 */
@Component
public class VoiceRelay extends AgentSocketRelay {

    static final String PATH = "/api/voice";

    public VoiceRelay(AgentProxySettings settings) {
        super(settings);
    }

    @Override
    String agentPath(HttpServletRequest request) {
        return PATH;
    }

    @Override
    Map<String, String> agentHeaders(HttpServletRequest request) {
        return Map.of();
    }
}
