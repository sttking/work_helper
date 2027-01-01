package com.daquv.quviweb.agent;

import java.io.IOException;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The agent's API, reached on the console's own origin, and quring's token issuer — its discovery, keys, client
 * registration and token endpoint, which outside clients call at this origin. Also the two screen-check doors
 * ({@code /ui-probe-entry}, {@code /ui-probe-accounts}): the agent has them only where it was given the check key, and
 * answers 404 elsewhere. Also the SCIM door ({@code /scim/v2}), which the customer's IdP calls at this origin, and
 * quring's own MCP Server ({@code /mcp/quring}) with its metadata, which another quring calls here — no other address under
 * {@code /mcp} is forwarded. Every method
 * goes through; the agent answers for it. The authorize step is a screen of this shell ({@code /oauth/authorize}), not
 * forwarded. Also {@code GET /native/versions}, the desktop app screen's list of installers, which the agent reads from the
 * release source, {@code /native/download/*}, the installers it lists, and {@code /native/update/**}, the files the desktop app updates itself from, {@code GET /native/browser}, where apps up to 0.4.1 ask whether their person is signed in, {@code /relay/**} and {@code POST /native/remote/stop-all}, where the app reads and answers the calls waiting for its person, and {@code POST /native/session}, where the app trades the code it was handed for its own sign-in session. {@code GET /api/apps/share-groups} is named so that the app read by id ({@code /api/apps/{id}}) does not take
 * it for an app.
 */
@Controller
public class AgentProxyController {

    /** The app's result of a call — a pulled 20 MB file as base64 rides it (RD-A20); the agent reads it to the same bound. */
    static final long RESULT_BODY_MAX = 28L * 1024 * 1024;

    private final AgentProxy proxy;
    private final AgentProxySettings settings;

    public AgentProxyController(AgentProxy proxy, AgentProxySettings settings) {
        this.proxy = proxy;
        this.settings = settings;
    }

    @PostMapping("/relay/{id}/result")
    public void result(HttpServletRequest request, HttpServletResponse response) throws IOException {
        proxy.forward(request, response, Math.max(RESULT_BODY_MAX, settings.maxRequestBytes()));
    }

    /** A file for a conversation or a room. The agent holds the attachment limits, which a deployment sets, and refuses with the reason; this hop only streams. */
    @PostMapping({"/api/sessions/{id}/files", "/api/sessions/{id}/files/edited", "/api/rooms/{id}/files"})
    public void attach(HttpServletRequest request, HttpServletResponse response) throws IOException {
        proxy.forward(request, response, Long.MAX_VALUE);
    }

    @RequestMapping({"/api/**", "/api/apps/share-groups", "/ui-probe-entry", "/ui-probe-accounts", "/oauth/token", "/oauth/register", "/oauth/jwks",
            "/.well-known/oauth-authorization-server", "/.well-known/openid-configuration", "/scim/v2/**", "/mcp/quring", "/.well-known/oauth-protected-resource/mcp/quring", "/native/versions", "/native/download/*", "/native/update/**", "/native/session", "/native/browser", "/native/remote/stop-all", "/native/ssh-issuer", "/native/command-rules", "/native/ssh-domains", "/native/hosts", "/relay/**"})
    public void forward(HttpServletRequest request, HttpServletResponse response) throws IOException {
        proxy.forward(request, response);
    }
}
