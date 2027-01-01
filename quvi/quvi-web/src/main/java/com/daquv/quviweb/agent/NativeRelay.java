package com.daquv.quviweb.agent;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The desktop app's socket ({@code /native/relay}), handed to the agent's with the app's sign-in cookie and {@code Origin} — the agent
 * judges both. No cookie is refused here as not signed in; the cookie goes on as a value and nothing else of the app's cookies does.
 */
@Component
public class NativeRelay extends AgentSocketRelay {

    private static final String AGENT_PATH = "/native/relay";
    private static final String LOGIN_COOKIE = "quvi_login";

    public NativeRelay(AgentProxySettings settings) {
        super(settings);
    }

    @Override
    String agentPath(HttpServletRequest request) {
        return AGENT_PATH;
    }

    @Override
    Map<String, String> agentHeaders(HttpServletRequest request) {
        String cookie = null;
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (LOGIN_COOKIE.equals(c.getName())) {
                    cookie = c.getValue();
                }
            }
        }
        if (cookie == null || cookie.isBlank() || cookie.indexOf(';') >= 0 || cookie.indexOf('\r') >= 0 || cookie.indexOf('\n') >= 0) {
            return null;
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Cookie", LOGIN_COOKIE + "=" + cookie);
        String origin = request.getHeader("Origin");
        if (origin != null) {
            headers.put("Origin", origin);
        }
        return headers;
    }
}
