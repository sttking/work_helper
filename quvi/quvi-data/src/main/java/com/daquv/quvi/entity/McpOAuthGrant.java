package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * MCP client 에 내준 권한 하나 — 행이 있으면 살아 있고, {@code refresh_jti} 가 지금 유효한 refresh token 하나의 id 다.
 * 회전은 지금 id 를 조건으로 건 갱신 한 문장이라 같은 refresh 를 함께 낸 쪽 중 하나만 이긴다.
 *
 * <p>client id·권한 속성 같은 본문은 한 칸을 넘을 수 있어 {@code quvi_text_store}(MCP_OAUTH_GRANT)에 있고, 만든 뒤 바뀌지 않는다.
 */
@Entity
@Table(name = "quvi_mcp_oauth_grant")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class McpOAuthGrant {

    @Id
    @Column(name = "grant_id", length = 36, nullable = false)
    private String grantId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "refresh_jti", length = 36, nullable = false)
    private String refreshJti;
}
