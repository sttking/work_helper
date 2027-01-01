package com.daquv.quviweb.agent;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/**
 * One connection of a conversation's sandbox ({@code /net-relay?host=&port=}), handed to the agent's with the sandbox's token. The
 * agent judges the token, the switch, the address and the person's app, and says why in one line when it refuses; here only that
 * there is a token and that the address is written in a shape worth asking about.
 */
@Component
public class NetRelay extends AgentSocketRelay {

    private static final String AGENT_PATH = "/net-relay";
    private static final Pattern TOKEN = Pattern.compile("Bearer [A-Za-z0-9._~+/=-]{1,4096}");

    public NetRelay(AgentProxySettings settings) {
        super(settings);
    }

    @Override
    String agentPath(HttpServletRequest request) {
        String host = request.getParameter("host");
        String port = request.getParameter("port");
        return AGENT_PATH + "?host=" + URLEncoder.encode(host == null ? "" : host, StandardCharsets.UTF_8) + "&port="
                + URLEncoder.encode(port == null ? "" : port, StandardCharsets.UTF_8);
    }

    @Override
    Map<String, String> agentHeaders(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        return auth != null && TOKEN.matcher(auth).matches() ? Map.of("Authorization", auth) : null;
    }
}
