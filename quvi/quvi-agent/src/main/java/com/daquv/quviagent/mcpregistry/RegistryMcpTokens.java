package com.daquv.quviagent.mcpregistry;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.RegisteredServerTokens;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpKeyRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;

/**
 * 등록부의 서버 하나를 부를 사람의 토큰과 그것을 싣는 헤더 — 서버의 {@link McpAuthMode} 에 따라 분기한다.
 */
final class RegistryMcpTokens implements PersonMcpTokens {

    private static final String AUTHORIZATION = "Authorization";

    private final McpServers servers;
    private final McpOAuthService grants;
    private final RegisteredServerTokens minted;
    private final ServiceTokenCache serviceTokens;

    RegistryMcpTokens(McpServers servers, McpOAuthService grants, RegisteredServerTokens minted) {
        this(servers, grants, minted, null);
    }

    RegistryMcpTokens(McpServers servers, McpOAuthService grants, RegisteredServerTokens minted,
                      ServiceTokenCache serviceTokens) {
        this.servers = servers;
        this.grants = grants;
        this.minted = minted;
        this.serviceTokens = serviceTokens;
    }

    @Override
    public String token(String person, URI server) {
        McpServer registered = registeredAt(server).orElse(null);
        if (registered == null) {
            return grants.token(person, server);
        }
        return switch (registered.authMode()) {
            case NONE, UNREAD -> null;
            case SERVICE_TOKEN -> serviceToken(registered);
            case SHARED_HEADER -> bearerFromHeaderValue(sharedHeaderValue(registered));
            case PERSONAL_KEY -> personalKey(person, registered);
            case OAUTH -> {
                if (!registered.quringIssued()) {
                    yield grants.token(person, server);
                }
                yield minted.mintFor(person, registered.audience(), servers.scopesHeld(person, registered.name()))
                        .orElse(null);
            }
        };
    }

    @Override
    public String rejected(String person, URI server, String sent) {
        McpServer registered = registeredAt(server).orElse(null);
        // 그 사람의 grant 로 부른 길만 거절을 되돌릴 수 있다 — 다른 모드의 token 은 quring 이 고치지 못한다.
        if (registered == null || registered.authMode() == McpAuthMode.OAUTH && !registered.quringIssued()) {
            return grants.rejected(person, server, sent);
        }
        return null;
    }

    @Override
    public Map.Entry<String, String> header(URI server, String token) {
        return registeredAt(server).filter(s -> s.authMode() == McpAuthMode.PERSONAL_KEY)
                .map(s -> personalKeyHeader(s, token)).orElseGet(() -> PersonMcpTokens.super.header(server, token));
    }

    private static Map.Entry<String, String> personalKeyHeader(McpServer server, String key) {
        String name = blank(server.authHeaderName()) ? AUTHORIZATION : server.authHeaderName();
        String prefix = blank(server.authHeaderPrefix()) ? "" : server.authHeaderPrefix().strip();
        if (prefix.isEmpty() && AUTHORIZATION.equalsIgnoreCase(name)) {
            prefix = "Bearer";
        }
        // 등록은 접두사의 끝 공백을 떼고 저장한다 — "Bearer" 같은 낱말은 띄우고, "token=" 처럼 기호로 끝나면 키를 바로 붙인다.
        if (!prefix.isEmpty() && Character.isLetterOrDigit(prefix.charAt(prefix.length() - 1))) {
            prefix += " ";
            // 사람이 키를 접두사째 등록했을 수 있다.
            if (key.regionMatches(true, 0, prefix, 0, prefix.length())) {
                key = key.substring(prefix.length()).strip();
            }
        }
        return Map.entry(name, prefix + key);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private Optional<McpServer> registeredAt(URI server) {
        String audience = McpServer.audienceOf(server);
        return servers.attachable().stream().filter(s -> s.audience().equals(audience)).findFirst();
    }

    private String serviceToken(McpServer server) {
        if (serviceTokens == null) {
            throw new IllegalStateException("SERVICE_TOKEN 클라이언트가 구성되지 않았습니다 (" + server.name() + ")");
        }
        McpServers.ServerAuthConfig cfg = servers.authConfig(server.name())
                .orElseThrow(() -> new IllegalStateException("MCP 서버 설정을 찾을 수 없음: " + server.name()));
        return serviceTokens.token(server.name(), cfg.oauthTokenUrl(), cfg.oauthClientId(), cfg.secret(),
                cfg.oauthScope(), server.audience());
    }

    private String sharedHeaderValue(McpServer server) {
        return servers.authConfig(server.name()).map(McpServers.ServerAuthConfig::secret).orElse(null);
    }

    private String personalKey(String person, McpServer server) {
        return servers.personalSecret(server.name(), person).orElseThrow(() -> new McpKeyRequired(server.name()));
    }

    private static String bearerFromHeaderValue(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return value.substring(7).strip();
        }
        return value;
    }
}
