package com.daquv.quviweb.agent;

import java.net.http.HttpRequest;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.daquv.quviweb.requestid.RequestIdFilter;

import jakarta.servlet.http.HttpServletRequest;

/**
 * What a hop must not carry on. Everything else goes through unchanged — the identity token's header name is the
 * deployment's front's to choose, so this proxy names none and never rewrites one. The browser's cookies never go,
 * except quring's own sign-in cookies on the sign-in and consent paths and the desktop app's update feed, and the browser binding of an MCP server
 * consent on its own path ({@link #signInCookies}).
 */
final class AgentProxyHeaders {

    private static final Set<String> HOP_BY_HOP = Set.of("connection", "keep-alive", "proxy-authenticate",
            "proxy-authorization", "te", "trailer", "transfer-encoding", "upgrade");

    // Host and Content-Length describe the hop's own message; Expect is answered by this hop, not the next.
    private static final Set<String> OWN_MESSAGE = Set.of("host", "content-length", "expect");

    private static final String COOKIE = "cookie";
    private static final String REQUEST_ID = RequestIdFilter.HEADER.toLowerCase(Locale.ROOT);

    // What describes a page request, not the person: left out where the agent is asked on a page's behalf (DEP-D20).
    private static final Set<String> PAGE_DESCRIBING = Set.of("accept", "accept-encoding", "range", "cache-control",
            "pragma", "if-modified-since", "if-none-match");

    // quring's sign-in session and its identity-provider round trip, both HttpOnly and set by the agent itself.
    private static final Set<String> SIGN_IN_COOKIES = Set.of("quvi_login", "quvi_idp");
    // The screen-check entry reads the sign-in cookie only to refuse a session that is already a check session. The desktop
    // app's update feed, sign-in check and calls are read by the app itself, which sends the sign-in cookie by hand: the cookie's own path is /api, so a
    // browser never sends it here.
    private static final List<String> SIGN_IN_PATHS = List.of("/api/auth/", "/api/oauth/", "/api/native/login-code", "/ui-probe-entry", "/native/update/", "/native/browser", "/native/remote/", "/native/ssh-issuer", "/native/command-rules", "/native/ssh-domains", "/native/hosts", "/relay/");
    // An MCP server consent ties its return to the browser that started it with a cookie of this prefix; the agent sets it
    // on the start and reads it on the return, both under this path. It must match the agent's prefix, or every return is
    // refused.
    private static final String MCP_OAUTH_PATH = "/api/mcp-oauth/";
    private static final String MCP_OAUTH_COOKIE_PREFIX = "quvi_mcp_oauth_";

    private AgentProxyHeaders() {
    }

    /**
     * The {@code Cookie} value to carry to the agent: only the sign-in cookies, only on the sign-in and consent paths and the update feed,
     * and only the MCP server consent's browser binding on that consent's path — elsewhere the agent is reached with the
     * access token alone. Null when there is nothing to carry.
     */
    static String signInCookies(String path, List<String> cookieHeaders) {
        boolean signIn = SIGN_IN_PATHS.stream().anyMatch(path::startsWith);
        boolean mcpConsent = path.startsWith(MCP_OAUTH_PATH);
        if (!signIn && !mcpConsent) {
            return null;
        }
        StringBuilder kept = new StringBuilder();
        for (String header : cookieHeaders) {
            for (String pair : header.split(";")) {
                String trimmed = pair.strip();
                int eq = trimmed.indexOf('=');
                String name = eq > 0 ? trimmed.substring(0, eq) : null;
                if (name != null && (signIn ? SIGN_IN_COOKIES.contains(name)
                        : name.startsWith(MCP_OAUTH_COOKIE_PREFIX))) {
                    kept.append(kept.isEmpty() ? "" : "; ").append(trimmed);
                }
            }
        }
        return kept.isEmpty() ? null : kept.toString();
    }

    /** Lower-case names to leave out of the request to the agent: the browser's cookies never go. */
    static Set<String> droppedFromRequest(List<String> connectionValues) {
        Set<String> dropped = dropped(connectionValues);
        dropped.add(COOKIE);
        dropped.addAll(OWN_MESSAGE);
        return dropped;
    }

    /** Puts the person's own headers, as the proxy would carry them minus what describes the page, on a request the agent is asked for them. */
    static void copyPersonHeaders(HttpServletRequest from, HttpRequest.Builder to) {
        Set<String> dropped = droppedFromRequest(Collections.list(from.getHeaders("Connection")));
        for (String name : Collections.list(from.getHeaderNames())) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (dropped.contains(lower) || PAGE_DESCRIBING.contains(lower)) {
                continue;
            }
            for (String value : Collections.list(from.getHeaders(name))) {
                to.header(name, value);
            }
        }
    }

    /** Lower-case names to leave out of the response to the browser. */
    static Set<String> droppedFromResponse(List<String> connectionValues) {
        Set<String> dropped = dropped(connectionValues);
        // The answer already carries this request's own ID; a second value would leave the browser two.
        dropped.add(REQUEST_ID);
        return dropped;
    }

    private static Set<String> dropped(List<String> connectionValues) {
        Set<String> dropped = new HashSet<>(HOP_BY_HOP);
        for (String value : connectionValues) {
            for (String token : value.split(",")) {
                String name = token.strip().toLowerCase(Locale.ROOT);
                if (!name.isEmpty()) {
                    dropped.add(name);
                }
            }
        }
        return dropped;
    }
}
