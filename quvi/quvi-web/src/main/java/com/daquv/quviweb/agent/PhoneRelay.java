package com.daquv.quviweb.agent;

import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The phone app's notification link ({@code /native/phone}), handed to the agent's with the key the app opens it with — the agent
 * judges it. Nothing else of the request goes on but how often the app wants to be written to. This hop writes nothing by itself:
 * every packet wakes a sleeping phone, and the agent and the app agree on how often that is.
 */
@Component
public class PhoneRelay extends AgentSocketRelay {

    private static final String AGENT_PATH = "/native/phone";
    private static final Pattern KEY = Pattern.compile("Bearer [A-Za-z0-9_-]{32,200}");
    private static final Pattern SECONDS = Pattern.compile("[0-9]{1,4}");

    public PhoneRelay(AgentProxySettings settings) {
        super(settings);
    }

    @Override
    boolean pingsCaller() {
        return false;
    }

    @Override
    String agentPath(HttpServletRequest request) {
        String every = request.getParameter("every");
        return every != null && SECONDS.matcher(every).matches() ? AGENT_PATH + "?every=" + every : AGENT_PATH;
    }

    @Override
    Map<String, String> agentHeaders(HttpServletRequest request) {
        String key = request.getHeader("Authorization");
        return key == null || !KEY.matcher(key).matches() ? null : Map.of("Authorization", key);
    }
}
