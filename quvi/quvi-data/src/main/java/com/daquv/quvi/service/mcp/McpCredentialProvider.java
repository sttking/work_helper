package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;

import java.util.Optional;

/**
 * MCP Server 호출에 실을 {@code Authorization} 헤더를 *호출자(userId) 기준으로* 결정하는 seam.
 *
 * <p>2점 모델의 강제 지점이다 — shared-secret 중간 티어는 존재하지 않는다:
 * <ul>
 *   <li>{@code NONE} → 헤더 없음(빈 Optional).</li>
 *   <li>{@code OAUTH} → (user × server) grant 의 audience-bound bearer. <b>Phase 2</b>.</li>
 * </ul>
 *
 * <p>이 추상으로 {@code HttpMcpToolClient} 가 인증 메커니즘에서 절연된다 — OAuth engine 이
 * 들어와도 client 의 요청 구성은 그대로다.
 */
public interface McpCredentialProvider {

    /**
     * @param userId 질문한 사용자(quvi_user PK). discovery 등 시스템 컨텍스트면 {@code null}.
     * @return {@code Authorization} 헤더 값. 무인증이면 빈 Optional.
     * @throws McpToolClient.McpClientException 인증을 만족할 수 없을 때(미구현 모드·grant 부재 등).
     *         tool-result 에러로 surface 되어 대화를 죽이지 않는다.
     */
    Optional<String> authorizationHeader(RemoteMcpServer server, String userId);
}
