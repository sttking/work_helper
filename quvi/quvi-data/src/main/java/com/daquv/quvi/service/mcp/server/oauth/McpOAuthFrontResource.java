package com.daquv.quvi.service.mcp.server.oauth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 앞단 proxy — QUVI 의 MCP 표면 앞에서 여러 MCP 서버를 하나로 보이게 하는 별도 서버 — 를 이 authorization server 의
 * 두 번째 resource 로 받는 설정. QUVI 는 그 proxy 가 무엇인지 모른다(주소·client·비밀뿐이다).
 *
 * <p>계약: 네 값이 다 있고 모양이 맞을 때만 켜진다. 일부만 있으면 조용히 반쯤 켜지지 않고 경고와 함께 꺼진다 — 꺼진 배포는
 * 이 클래스가 없는 것과 같다. 비밀은 원문이 아니라 SHA-256 hex 로 받는다: 무작위로 만든 비밀을 한 번 해시해 두면 설정이
 * 새도 비밀은 새지 않고, 확인은 들어온 비밀을 같은 해시로 만들어 상수 시간으로 견준다.
 */
@Slf4j
@Component
public class McpOAuthFrontResource {

    /** 그 proxy 가 사람을 확인하려고 이 authorization server 에 돌아오는 주소의 꼬리 — resource 주소 아래에 고정이다. */
    public static final String IDENTIFY_PATH = "/connect/identify";

    private final String url;
    private final String name;
    private final String clientId;
    private final byte[] secretHash;

    @Autowired
    public McpOAuthFrontResource(@Value("${quvi.oauth.front-resource.url:}") String url,
                                 @Value("${quvi.oauth.front-resource.name:}") String name,
                                 @Value("${quvi.oauth.front-resource.client-id:}") String clientId,
                                 @Value("${quvi.oauth.front-resource.client-secret-hash:}") String clientSecretHash) {
        String u = trim(url);
        String n = trim(name);
        String c = trim(clientId);
        String h = trim(clientSecretHash);
        boolean any = !(u.isEmpty() && n.isEmpty() && c.isEmpty() && h.isEmpty());
        if (!any) {
            this.url = null;
            this.name = null;
            this.clientId = null;
            this.secretHash = null;
            return;
        }
        String problem = problemOf(u, n, c, h);
        if (problem != null) {
            // 값이 일부만 있거나 모양이 틀렸다 — 켜지 않는다. 비밀 값은 적지 않는다.
            log.warn("quvi.oauth.front-resource 를 켜지 않는다: {}", problem);
            this.url = null;
            this.name = null;
            this.clientId = null;
            this.secretHash = null;
            return;
        }
        this.url = u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
        this.name = n;
        this.clientId = c;
        this.secretHash = HexFormat.of().parseHex(h.toLowerCase(Locale.ROOT));
    }

    private static String problemOf(String url, String name, String clientId, String hash) {
        if (url.isEmpty() || name.isEmpty() || clientId.isEmpty() || hash.isEmpty()) {
            return "url·name·client-id·client-secret-hash 네 값이 모두 있어야 한다";
        }
        if (!hash.matches("[0-9a-fA-F]{64}")) {
            return "client-secret-hash 는 비밀의 SHA-256 을 16진수 64자로 적는다(원문이 아니다)";
        }
        return McpOAuthServer.httpUrlProblem(url);
    }

    public boolean enabled() {
        return url != null;
    }

    public String url() {
        return url;
    }

    public String name() {
        return name;
    }

    public String clientId() {
        return clientId;
    }

    /** 그 proxy 가 사람을 확인하는 인가 요청이 돌아오는 주소 — 이 client 의 유일한 redirect_uri 다. */
    public String redirectUri() {
        return url + IDENTIFY_PATH;
    }

    public boolean isClient(String candidate) {
        return enabled() && candidate != null && candidate.equals(clientId);
    }

    public boolean matchesResource(String resource) {
        return enabled() && McpOAuthServer.normalize(resource) != null
                && McpOAuthServer.normalize(resource).equals(McpOAuthServer.normalize(url));
    }

    /** 이 client 의 비밀인가. 상수 시간 비교다. */
    public boolean authenticates(String candidateClientId, String candidateSecret) {
        if (!isClient(candidateClientId) || candidateSecret == null) {
            return false;
        }
        try {
            byte[] presented = MessageDigest.getInstance("SHA-256")
                    .digest(candidateSecret.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(presented, secretHash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
