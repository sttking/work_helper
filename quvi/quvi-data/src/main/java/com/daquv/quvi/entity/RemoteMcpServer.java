package com.daquv.quvi.entity;

import java.util.List;
import java.util.regex.Pattern;

import com.daquv.quvi.client.egress.EndpointCandidates;
import com.daquv.quvi.service.atrest.SecretCipher;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * MCP(Model Context Protocol) 서버 연결 정의.
 *
 * <p>quvi-data 가 <b>client</b> 로서 소비하는 외부 MCP Server의 연결 정보만 보유한다.
 * 도구 스펙(name/description/inputSchema)은 여기 저장하지 않는다 — 그건 원격 서버가
 * 정본이고 {@code McpToolRegistry} 가 {@code tools/list} 결과를 캐시한다
 *
 * <p>인증은 2점 모델({@link McpAuthMode}: 무인증 | OAuth 2.1)이다 — shared-secret 중간
 * 티어는 없다. ⚠️ 이 행에는 <b>client 자격증명만</b> 둔다 — OAUTH 모드의 per-user 토큰 발급·보관은
 * {@code quvi_mcp_user_grant}((user × server) grant)에 살고, 발급 흐름은
 * {@code McpOAuthService}/{@code McpOAuthController} 소관이다.
 */
@Entity
@Table(name = "quvi_mcp_server")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RemoteMcpServer {

    public static final int MAX_ENDPOINT = 512;

    private static final Pattern ABSOLUTE = Pattern.compile("(?i)https?://.+");

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_mcp_server")
    @SequenceGenerator(name = "seq_quvi_mcp_server", sequenceName = "seq_quvi_mcp_server", allocationSize = 50)
    private Long id;

    /** 도구 namespacing prefix 로 쓰이는 서버 별칭 (예: "sap" → "sap__post_invoice"). 고유. */
    @Column(name = "alias", nullable = false, length = 100)
    private String alias;

    @Column(name = "transport", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private McpTransport transport = McpTransport.HTTP;

    /** HTTP transport: streamable-HTTP JSON-RPC 엔드포인트 URL. */
    @Column(name = "endpoint", nullable = false, length = MAX_ENDPOINT)
    private String endpoint;

    /** 인증 모드. NONE=무인증, OAUTH=per-user OAuth 2.1. 기본 NONE. */
    @Column(name = "auth_mode", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private McpAuthMode authMode = McpAuthMode.NONE;

    /** OAUTH: 고객사 AS 에 사전등록된 quvi client id. */
    @Column(name = "oauth_client_id", length = 255)
    private String oauthClientId;

    /** OAUTH: confidential client secret. {@code SecretCipher} 로 암호화 저장. */
    @Column(name = "oauth_client_secret_enc", length = 4000)
    private String oauthClientSecretEnc;

    /** OAUTH: AS issuer URL. discovery(PRM/401) 되면 비워둔다. */
    @Column(name = "oauth_issuer", length = 512)
    private String oauthIssuer;

    /** OAUTH: 요청 scope (공백 구분). 401 challenge 로 받으면 비워둔다. */
    @Column(name = "oauth_scopes", length = 2000)
    private String oauthScopes;

    @Column(name = "description", length = 4000)
    private String description;

    @Column(name = "enabled", nullable = false)
    @Builder.Default
    private boolean enabled = true;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** endpoint 칸에 서버를 쉼표·공백으로 여럿 적으면 이중화다 — 적은 순서가 우선순위다. */
    public List<String> endpointCandidates() {
        List<String> listed = EndpointCandidates.parse(endpoint);
        if (listed.isEmpty()) {
            return listed;
        }
        // 쉼표가 든 주소 하나(…?tools=a,b)를 둘로 가르지 않는다 — 조각이 모두 주소일 때만 목록이다. quring-agent 의 McpEndpoints 와 같은 규칙.
        return listed.size() > 1 && listed.stream().allMatch(s -> ABSOLUTE.matcher(s).matches())
                ? listed : List.of(endpoint.strip());
    }

    /** 서버를 가리키는 식별자로 쓸 때(RFC 8707 resource 등)의 값 — 후보가 여럿이어도 늘 첫 후보라 바뀌지 않는다. */
    public String primaryEndpoint() {
        List<String> candidates = endpointCandidates();
        return candidates.isEmpty() ? endpoint : candidates.get(0);
    }
}
