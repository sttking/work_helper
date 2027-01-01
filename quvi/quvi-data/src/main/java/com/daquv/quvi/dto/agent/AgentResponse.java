package com.daquv.quvi.dto.agent;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quvi.dto.agent.content.ContentPart;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 모든 내부 agent(chat·…)의 공통 응답 envelope. 클라이언트가 의존하는 <b>안정 계약</b>:
 * status·식별자·content·error·usage. 세부는 {@code content} 의 {@link ContentPart} 에 산다.
 *
 * <p>top-level 필드는 camelCase 유지(기존 {@code workflowId}/{@code sessionId} 소비와 동일) — snake 는
 * content part 내부에서만(web_quvi content-item 정렬). {@code @JsonInclude(NON_NULL)} 로 비어있는 칸 생략.</p>
 *
 * <p>(nl2sql-direct 의 외부 계약은 본 envelope 을 쓰지 않는다.)</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AgentResponse {

    /** 통합 상태 (success/waitingRequired/errorAnswer 대체). */
    private AgentStatus status;

    /** 서버 발급 turn 핸들 (streaming subscribe·cancel 참조). */
    private String workflowId;

    /** conversation thread 식별자 (요청 echo). */
    private String sessionId;

    /** turn 분류 — "fresh" | "resume" (구 workflowType, user-facing 이름). */
    private String turnType;

    /** 응답 본문 — 확장 가능한 part 들. */
    @Builder.Default
    private List<ContentPart> content = new ArrayList<>();

    /** 구조적 에러 (status=FAILED 일 때). */
    private ErrorInfo error;

    /** 실행 메트릭(옵션). */
    private Usage usage;
}
