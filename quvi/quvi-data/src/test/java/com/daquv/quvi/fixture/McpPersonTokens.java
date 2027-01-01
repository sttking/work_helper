package com.daquv.quvi.fixture;

import com.daquv.quvi.service.mcp.oauth.PkceUtil;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Access tokens a person consented to give an MCP client — the code behind the consent screen, exchanged at the token
 * endpoint. Unlike {@link McpOAuthServer#firstPartyAccess}, such a token stands a connection on the one door.
 */
public final class McpPersonTokens {

    private static final String REDIRECT = "http://127.0.0.1:33418/callback";

    private McpPersonTokens() {
    }

    /** The token for the one door, as a client configured with the {@code /mcp/data} address holds it. */
    public static String of(McpOAuthServer oauth, String userId) {
        return of(oauth, userId, oauth.issuer() + McpServer.ENDPOINT_DATA);
    }

    public static String of(McpOAuthServer oauth, String userId, String resource) {
        String clientId = (String) oauth.register(Map.of("client_name", "Claude Code",
                "redirect_uris", List.of(REDIRECT))).get("client_id");
        String verifier = PkceUtil.newVerifier();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", REDIRECT);
        params.put("code_challenge", PkceUtil.challengeS256(verifier));
        params.put("code_challenge_method", "S256");
        params.put("resource", resource);
        params.put("state", "s");
        String code = oauth.issueCode(userId, oauth.validateAuthorize(params), null);
        return oauth.token(Map.of("grant_type", "authorization_code", "client_id", clientId, "code", code,
                "redirect_uri", REDIRECT, "code_verifier", verifier), null).accessToken();
    }
}
