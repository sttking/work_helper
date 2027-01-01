package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AS 엔드포인트 발견 (RFC 9728 PRM → RFC 8414 / OIDC discovery).
 *
 * <p>issuer 결정: {@code RemoteMcpServer.oauthIssuer} 가 있으면 그걸 쓰고, 없으면 MCP 엔드포인트의
 * Protected Resource Metadata(`.well-known/oauth-protected-resource`)에서 `authorization_servers[0]`.
 * 그 다음 issuer 의 `.well-known/oauth-authorization-server` 또는 `.well-known/openid-configuration`
 * 에서 authorize/token 엔드포인트를 얻는다. well-known 은 RFC 대로 URL 의 path 앞에 끼운 곳을 먼저 본다.
 * 결과는 issuer 별로, PRM 에서 얻은 issuer 는 엔드포인트 별로 캐시한다.
 *
 * <p>S256 미지원 AS 는 거부(MCP 인증 스펙 MUST). MCP 서버가 알려 준 AS 는 그 PRM 의 resource 가 이 엔드포인트(여럿을
 * 적었으면 첫 서버)이고 https 일 때만 믿으며, client secret 이 있는 MCP Server 는 발견하지 않고 설정한 issuer 만 쓴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuthDiscoveryService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final EgressHttpClient egress;

    @Value("${app.mcp.response-timeout-ms:30000}")
    private long timeoutMs;

    private final Map<String, OAuthEndpoints> cache = new ConcurrentHashMap<>();

    private final Map<String, String> prmIssuerByEndpoint = new ConcurrentHashMap<>();

    // computeIfAbsent 는 쓰지 않는다 — 그 안에서 HTTP(후보마다 timeoutMs)를 돌리면 같은 bin 의 다른 issuer 해석까지 막힌다.
    // 동시에 처음 들어온 호출은 각자 조회하고 먼저 넣은 값을 함께 쓴다.
    public OAuthEndpoints resolve(RemoteMcpServer server) {
        String issuer = resolveIssuer(server);
        OAuthEndpoints cached = cache.get(issuer);
        if (cached != null) {
            return cached;
        }
        OAuthEndpoints fetched = fetchAsMetadata(issuer);
        OAuthEndpoints raced = cache.putIfAbsent(issuer, fetched);
        return raced != null ? raced : fetched;
    }

    /** 캐시 무효화 (MCP Server 설정 변경 시). */
    public void evict() {
        cache.clear();
        prmIssuerByEndpoint.clear();
    }

    private String resolveIssuer(RemoteMcpServer server) {
        if (server.getOauthIssuer() != null && !server.getOauthIssuer().isBlank()) {
            return stripTrailingSlash(server.getOauthIssuer().trim());
        }
        // PRM 은 MCP 서버가 쓰는 값이라, 서버가 뚫리거나 http 길에 중간자가 있으면 고른 AS 로 client secret 과
        // refresh token 이 간다. secret 은 관리자가 고른 AS 에만 보낸다.
        if (server.getOauthClientSecretEnc() != null && !server.getOauthClientSecretEnc().isBlank()) {
            throw new McpToolClient.McpClientException(
                    "OAuth issuer 미설정 (alias=" + server.getAlias()
                            + "): client secret 이 있는 MCP Server 는 issuer 를 직접 설정해야 함");
        }
        // 이 캐시는 위의 secret 검사 뒤에 본다 — 앞에 두면 secret 이 나중에 생긴 서버가 PRM 이 고른 AS 로 secret 을 보낸다.
        String endpointKey = String.join(",", server.endpointCandidates());
        String cachedIssuer = prmIssuerByEndpoint.get(endpointKey);
        if (cachedIssuer != null) {
            return cachedIssuer;
        }
        JsonNode prm = getPrm(server);
        if (!hasAuthorizationServers(prm)) {
            throw new McpToolClient.McpClientException(
                    "OAuth AS 발견 실패 (alias=" + server.getAlias()
                            + "): issuer 미설정이고 PRM 에 이 엔드포인트를 resource 로 밝힌 authorization_servers 없음");
        }
        String issuer = stripTrailingSlash(prm.path("authorization_servers").get(0).asText());
        if (!isHttps(issuer)) {
            throw new McpToolClient.McpClientException(
                    "PRM 이 알려 준 AS 가 https 가 아님 — 진행 거부 (alias=" + server.getAlias()
                            + ", issuer=" + issuer + "). http AS 는 issuer 를 직접 설정해야 함");
        }
        prmIssuerByEndpoint.putIfAbsent(endpointKey, issuer);
        return issuer;
    }

    private OAuthEndpoints fetchAsMetadata(String issuer) {
        JsonNode meta = null;
        Exception lastFailure = null;
        for (String url : asMetadataUrls(issuer)) {
            try {
                meta = getJson(url);
            } catch (Exception e) {
                // 앞 자리에 없는 건 흔하다 — 후보마다는 DEBUG, 모든 자리가 실패했을 때만 WARN 으로 남긴다.
                log.debug("OAuth discovery GET 실패 ({}): {}", url, e.toString());
                lastFailure = e;
            }
            if (meta != null) {
                break;
            }
        }
        if (meta == null) {
            log.warn("OAuth AS metadata 발견 실패 (issuer={}): {}", issuer,
                    lastFailure != null ? lastFailure.toString() : "모든 자리가 빈 응답");
            throw new McpToolClient.McpClientException(
                    "OAuth AS metadata 발견 실패 (issuer=" + issuer + ")", lastFailure);
        }
        String authz = meta.path("authorization_endpoint").asText(null);
        String token = meta.path("token_endpoint").asText(null);
        if (authz == null || token == null) {
            throw new McpToolClient.McpClientException(
                    "AS metadata 에 authorization_endpoint/token_endpoint 없음 (issuer=" + issuer + ")");
        }
        // https 로 읽은 metadata 가 http 엔드포인트를 주면 code·client secret·refresh token 이 평문으로 나간다.
        if (isHttps(issuer) && (!isHttps(authz) || !isHttps(token))) {
            throw new McpToolClient.McpClientException(
                    "AS metadata 의 authorization_endpoint/token_endpoint 가 https 가 아님 — 진행 거부 (issuer=" + issuer + ")");
        }
        List<String> methods = new ArrayList<>();
        JsonNode m = meta.path("code_challenge_methods_supported");
        if (m.isArray()) {
            m.forEach(n -> methods.add(n.asText()));
        }
        OAuthEndpoints ep = new OAuthEndpoints(issuer, authz, token, methods);
        if (!ep.supportsS256()) {
            throw new McpToolClient.McpClientException(
                    "AS 가 PKCE S256 을 지원하지 않음 — 진행 거부 (issuer=" + issuer + ")");
        }
        log.info("OAuth AS 발견: issuer={}, authorize={}, token={}", issuer, authz, token);
        return ep;
    }

    // RFC 8414 은 issuer 의 path 앞에 끼우고, OIDC Discovery 는 issuer 끝에 붙인다(끼운 꼴은 RFC 8414 §5 의 호환 위치).
    // RFC 8414 를 issuer 끝에 붙인 꼴은 그 자리에만 내는 AS 를 위해 마지막에 둔다. path 없는 issuer 면 앞의 두 개로 줄어든다.
    static List<String> asMetadataUrls(String issuer) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        URI u = parseAbsolute(issuer);
        if (u != null) {
            String origin = u.getScheme() + "://" + u.getRawAuthority();
            String path = pathOf(u);
            urls.add(origin + "/.well-known/oauth-authorization-server" + path);
            urls.add(origin + "/.well-known/openid-configuration" + path);
        }
        urls.add(issuer + "/.well-known/openid-configuration");
        urls.add(issuer + "/.well-known/oauth-authorization-server");
        return new ArrayList<>(urls);
    }

    // RFC 9728 은 resource(MCP 엔드포인트)의 path 앞에 끼운다. origin 바로 아래는 path 없이 내는 서버를 위한 다음 자리.
    static List<String> prmUrls(String mcpEndpoint) {
        URI u = URI.create(mcpEndpoint);
        String origin = u.getScheme() + "://" + u.getRawAuthority();
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        urls.add(origin + "/.well-known/oauth-protected-resource" + pathOf(u));
        urls.add(origin + "/.well-known/oauth-protected-resource");
        return new ArrayList<>(urls);
    }

    private JsonNode getPrm(RemoteMcpServer server) {
        try {
            // 닿지 못한 서버는 같은 호출 안에서 다음 후보로 넘어간다 — 다른 MCP 호출과 같은 길.
            JsonNode prm = EndpointHealth.shared().call(server.endpointCandidates(), EgressTarget.CUSTOMER_BOUNDARY,
                    at -> readPrm(at, server.primaryEndpoint()));
            if (prm != null) {
                return prm;
            }
        } catch (IOException e) {
            log.warn("OAuth discovery PRM GET 실패 (alias={}): {}", server.getAlias(), e.toString());
            throw new McpToolClient.McpClientException(
                    "OAuth discovery PRM GET 실패 (alias=" + server.getAlias() + ")", e);
        }
        throw new McpToolClient.McpClientException("OAuth discovery PRM GET 실패 (alias=" + server.getAlias() + ")");
    }

    // 닿지 못한 실패는 바로 던져야 다음 후보 서버로 넘어간다. 닿았는데 그 자리에 PRM 이 없으면(404·JSON 아님) 다음 자리를 본다.
    // 닿았지만 쓸 PRM 이 없으면 빈 객체 — 다음 후보 서버로 넘기지 않는다.
    // 어느 서버에서 읽든 resource 는 첫 서버여야 한다 — token 요청이 그 주소를 resource 로 보낸다.
    private JsonNode readPrm(String at, String resource) throws IOException {
        boolean answered = false;
        IOException miss = null;
        String originRoot = originOf(at) + "/.well-known/oauth-protected-resource";
        for (String url : prmUrls(at)) {
            try {
                String body = egress.getJson(EgressTarget.CUSTOMER_BOUNDARY, url, null, timeoutMs);
                if (body == null || body.isBlank()) {
                    continue;
                }
                JsonNode node = MAPPER.readTree(body);
                answered = true;
                if (!hasAuthorizationServers(node)) {
                    continue;
                }
                if (namesResource(node, resource) || (url.equals(originRoot) && namesResource(node, originOf(resource)))) {
                    return node;
                }
                log.warn("OAuth discovery PRM 의 resource 가 MCP 엔드포인트와 다름 — 무시 ({}): 기대={}, resource={}",
                        url, resource, node.path("resource").asText(null));
            } catch (IOException e) {
                if (EndpointHealth.isUnreachable(e)) {
                    throw e;
                }
                miss = e;
            }
        }
        if (answered) {
            return MAPPER.createObjectNode();
        }
        if (miss != null) {
            throw miss;
        }
        return null;
    }

    private static boolean hasAuthorizationServers(JsonNode prm) {
        JsonNode servers = prm.path("authorization_servers");
        return servers.isArray() && servers.size() > 0;
    }

    // RFC 9728: resource 는 well-known 주소를 만든 식별자와 같아야 한다 — 다르면 다른 자원의 metadata 를 옮겨 온 것이다.
    // origin 바로 아래 자리는 origin 을 resource 로 내는 서버가 있어 origin 도 받는다(readPrm).
    private static boolean namesResource(JsonNode prm, String resourceId) {
        String resource = prm.path("resource").asText(null);
        return resource != null && canonical(resource).equals(canonical(resourceId));
    }

    private static String canonical(String url) {
        String trimmed = url.trim();
        URI u = parseAbsolute(trimmed);
        if (u == null) {
            return stripTrailingSlash(trimmed);
        }
        String query = u.getRawQuery() == null ? "" : "?" + u.getRawQuery();
        return u.getScheme().toLowerCase(Locale.ROOT) + "://" + u.getRawAuthority().toLowerCase(Locale.ROOT)
                + pathOf(u) + query;
    }

    private static String originOf(String url) {
        URI u = URI.create(url);
        return u.getScheme() + "://" + u.getRawAuthority();
    }

    private static boolean isHttps(String url) {
        URI u = parseAbsolute(url);
        return u != null && "https".equalsIgnoreCase(u.getScheme());
    }

    private static URI parseAbsolute(String url) {
        try {
            URI u = URI.create(url);
            return (u.getScheme() == null || u.getRawAuthority() == null) ? null : u;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String pathOf(URI u) {
        String path = u.getRawPath();
        return path == null ? "" : stripTrailingSlash(path);
    }

    private JsonNode getJson(String url) throws IOException {
        String body = egress.getJson(EgressTarget.CUSTOMER_BOUNDARY, url, null, timeoutMs);
        return (body == null || body.isBlank()) ? null : MAPPER.readTree(body);
    }

    private static String stripTrailingSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
