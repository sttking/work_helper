package com.daquv.quviagent.mcp.oauth;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpEndpoints;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * MCP 서버의 인가 서버 찾기 — 그 서버의 Protected Resource Metadata(RFC 9728)가 밝힌 {@code authorization_servers[0]} 의
 * metadata(RFC 8414, OIDC discovery). well-known 은 RFC 대로 주소의 path 앞에 끼운 자리를 먼저 본다. 인가 서버는 MCP 서버 주소마다,
 * metadata 는 인가 서버마다 기억한다.
 *
 * <p>PRM 은 그 resource 가 이 MCP 서버의 주소일 때만 믿는다. https 인 MCP 서버가 밝힌 인가 서버는 https 여야 하고, https 로 읽은
 * metadata 의 엔드포인트도 https 여야 한다. S256 을 받지 않는 인가 서버는 쓰지 않는다(MCP 인증 규격).
 */
@Slf4j
public class OAuthDiscovery {

    private static final long TIMEOUT_MS = 30_000L;

    @FunctionalInterface
    interface JsonGet {
        /** @return 본문. 비었으면 null — 2xx 밖은 {@link IOException} */
        String get(String url) throws IOException;
    }

    private final JsonGet http;
    private volatile Function<String, List<URI>> listed = server -> List.of(URI.create(server));
    private final Map<String, OAuthEndpoints> byIssuer = new ConcurrentHashMap<>();
    private final Map<String, String> issuerByServer = new ConcurrentHashMap<>();

    OAuthDiscovery(EgressHttpClient egress) {
        this(url -> egress.getJson(EgressTarget.CUSTOMER_BOUNDARY, url, Map.of(),
                TIMEOUT_MS));
    }

    OAuthDiscovery(JsonGet http) {
        this.http = http;
    }

    void listedServers(Function<String, List<URI>> listed) {
        this.listed = listed;
    }

    // computeIfAbsent 를 쓰지 않는다 — 그 안에서 HTTP 를 돌리면 같은 bin 의 다른 서버 해석까지 막힌다. 처음 동시에 온 호출은 각자
    // 읽고 먼저 넣은 값을 함께 쓴다.
    OAuthEndpoints resolve(String server) {
        String issuer = issuerOf(server);
        OAuthEndpoints cached = byIssuer.get(issuer);
        if (cached != null) {
            return cached;
        }
        OAuthEndpoints fetched = fetchAsMetadata(issuer);
        OAuthEndpoints raced = byIssuer.putIfAbsent(issuer, fetched);
        return raced != null ? raced : fetched;
    }

    private String issuerOf(String server) {
        String cached = issuerByServer.get(server);
        if (cached != null) {
            return cached;
        }
        JsonNode prm = readPrm(server);
        String issuer = stripTrailingSlash(prm.path("authorization_servers").get(0).asText());
        // PRM 은 MCP 서버가 쓰는 값이라, 서버가 뚫리거나 http 길에 중간자가 있으면 고른 인가 서버로 code 와 refresh token 이 간다.
        // 서버 자신이 http 면 그 길의 토큰이 이미 같은 만큼 드러나 있다 — 그때만 http 인가 서버를 받는다.
        if (isHttps(server) && !isHttps(issuer)) {
            throw new McpClientException("PRM 이 알려 준 인가 서버가 https 가 아님 — 진행 거부 (server=" + server
                    + ", issuer=" + issuer + ")");
        }
        issuerByServer.putIfAbsent(server, issuer);
        return issuer;
    }

    // 여럿을 적은 서버면 닿는 첫 서버에서 읽는다 — 어디서 읽든 resource 는 첫 서버여야 한다. https 서버의 PRM 을 http 로 읽지 않는다:
    // 그 길의 중간자가 인가 서버를 고른다.
    private JsonNode readPrm(String server) {
        List<URI> readable = listed.apply(server).stream()
                .filter(s -> !isHttps(server) || isHttps(s.toString())).toList();
        List<URI> order = McpEndpoints.order(readable, PcRoute.current(), EgressTarget.CUSTOMER_BOUNDARY);
        for (int i = 0; ; i++) {
            try {
                return readPrmAt(order.get(i).toString(), server);
            } catch (McpClientException e) {
                if (i + 1 == order.size() || !McpEndpoints.unreached(e)) {
                    throw e;
                }
            }
        }
    }

    // 그 자리에 PRM 이 없으면(404·JSON 아님) 다음 자리를 본다. 어느 자리도 이 서버를 resource 로 밝히지 않으면 실패다.
    private JsonNode readPrmAt(String at, String server) {
        String originRoot = originOf(at) + "/.well-known/oauth-protected-resource";
        Exception last = null;
        for (String url : prmUrls(at)) {
            JsonNode node;
            try {
                String body = http.get(url);
                if (body == null || body.isBlank()) {
                    continue;
                }
                node = JsonMappers.DEFAULT.readTree(body);
            } catch (PcRouteUnavailable e) {
                throw e;
            } catch (Exception e) {
                last = e;
                continue;
            }
            if (!hasAuthorizationServers(node)) {
                continue;
            }
            if (namesResource(node, server) || (url.equals(originRoot) && namesResource(node, originOf(server)))) {
                return node;
            }
            log.warn("PRM 의 resource 가 MCP 서버 주소와 다름 — 무시 ({}): resource={}", url,
                    node.path("resource").asText(null));
        }
        if (last != null) {
            log.warn("OAuth discovery PRM GET 실패 (server={}): {}", at, last.toString());
        }
        throw new McpClientException("OAuth 인가 서버 발견 실패 (server=" + server
                + "): PRM 에 이 주소를 resource 로 밝힌 authorization_servers 없음", last);
    }

    private OAuthEndpoints fetchAsMetadata(String issuer) {
        JsonNode meta = null;
        Exception lastFailure = null;
        for (String url : asMetadataUrls(issuer)) {
            try {
                String body = http.get(url);
                meta = body == null || body.isBlank() ? null : JsonMappers.DEFAULT.readTree(body);
            } catch (PcRouteUnavailable e) {
                throw e;
            } catch (Exception e) {
                // 앞 자리에 없는 것은 흔하다 — 자리마다는 DEBUG, 모든 자리가 실패했을 때만 WARN 이다.
                log.debug("OAuth discovery GET 실패 ({}): {}", url, e.toString());
                lastFailure = e;
            }
            if (meta != null) {
                break;
            }
        }
        if (meta == null) {
            log.warn("OAuth 인가 서버 metadata 발견 실패 (issuer={}): {}", issuer,
                    lastFailure != null ? lastFailure.toString() : "모든 자리가 빈 응답");
            throw new McpClientException("OAuth 인가 서버 metadata 발견 실패 (issuer=" + issuer + ")", lastFailure);
        }
        String authz = meta.path("authorization_endpoint").asText(null);
        String token = meta.path("token_endpoint").asText(null);
        String registration = meta.path("registration_endpoint").asText(null);
        if (authz == null || token == null) {
            throw new McpClientException("인가 서버 metadata 에 authorization_endpoint/token_endpoint 없음 (issuer="
                    + issuer + ")");
        }
        // https 로 읽은 metadata 가 http 엔드포인트를 주면 code·refresh token 이 평문으로 나간다.
        if (isHttps(issuer) && (!isHttps(authz) || !isHttps(token) || (registration != null && !isHttps(registration)))) {
            throw new McpClientException("인가 서버 metadata 의 엔드포인트가 https 가 아님 — 진행 거부 (issuer=" + issuer + ")");
        }
        List<String> methods = new ArrayList<>();
        meta.path("code_challenge_methods_supported").forEach(n -> methods.add(n.asText()));
        OAuthEndpoints ep = new OAuthEndpoints(issuer, authz, token, registration,
                meta.path("client_id_metadata_document_supported").asBoolean(false), methods);
        if (!ep.supportsS256()) {
            throw new McpClientException("인가 서버가 PKCE S256 을 지원하지 않음 — 진행 거부 (issuer=" + issuer + ")");
        }
        log.info("OAuth 인가 서버 발견: issuer={}, authorize={}, token={}, registration={}, metadataDocuments={}", issuer,
                authz, token, registration, ep.metadataDocuments());
        return ep;
    }

    // RFC 8414 는 issuer 의 path 앞에 끼우고, OIDC Discovery 는 issuer 끝에 붙인다(끼운 꼴은 RFC 8414 의 호환 위치).
    // RFC 8414 를 issuer 끝에 붙인 꼴은 그 자리에만 내는 서버를 위해 마지막에 둔다. path 없는 issuer 면 앞의 두 개로 줄어든다.
    public static List<String> asMetadataUrls(String issuer) {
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

    // RFC 9728 은 resource 의 path 앞에 끼운다. origin 바로 아래는 path 없이 내는 서버를 위한 다음 자리.
    static List<String> prmUrls(String server) {
        URI u = URI.create(server);
        String origin = u.getScheme() + "://" + u.getRawAuthority();
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        urls.add(origin + "/.well-known/oauth-protected-resource" + pathOf(u));
        urls.add(origin + "/.well-known/oauth-protected-resource");
        return new ArrayList<>(urls);
    }

    private static boolean hasAuthorizationServers(JsonNode prm) {
        JsonNode servers = prm.path("authorization_servers");
        return servers.isArray() && !servers.isEmpty();
    }

    // RFC 9728: resource 는 well-known 주소를 만든 식별자와 같아야 한다 — 다르면 다른 자원의 metadata 를 옮겨 온 것이다.
    private static boolean namesResource(JsonNode prm, String resourceId) {
        String resource = prm.path("resource").asText(null);
        return resource != null && canonical(resource).equals(canonical(resourceId));
    }

    static String canonical(String url) {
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

    static boolean isHttps(String url) {
        URI u = parseAbsolute(url);
        return u != null && "https".equalsIgnoreCase(u.getScheme());
    }

    private static URI parseAbsolute(String url) {
        try {
            URI u = URI.create(url);
            return u.getScheme() == null || u.getRawAuthority() == null ? null : u;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String pathOf(URI u) {
        String path = u.getRawPath();
        return path == null ? "" : stripTrailingSlash(path);
    }

    private static String stripTrailingSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
