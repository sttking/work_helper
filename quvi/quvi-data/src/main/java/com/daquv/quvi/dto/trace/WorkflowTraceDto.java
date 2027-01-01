package com.daquv.quvi.dto.trace;

import com.daquv.quvi.service.agent.NodeEffort;
import com.daquv.quvi.service.trace.TraceReading;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 발화 하나의 실행 개요 — node 와 generation 의 뼈대만 담는다.
 *
 * <p>node state·prompt·output 은 한 건이 수십 MB 까지 가므로 싣지 않고 있고/없고만 알린다.
 * 본문은 화면이 펼칠 때 건별로 따로 읽는다.
 *
 * <p>{@code profile}·{@code sqlAttempts} 는 예외적으로 본문을 싣는다 — 수 KB 라 lazy 로 미룰
 * 이유가 없고, 나눠 받으면 화면이 요약 한 줄을 그리는 데 왕복이 하나 더 든다. 기록이 없는
 * 발화(도입 이전·기록 실패·진행 중)면 {@code null} 이고 화면은 블록을 통째로 감춘다.
 */
public record WorkflowTraceDto(
        String workflowId,
        /** 사용자가 실제로 친 말. 발화 행에 없어 따로 채워진다 — 답을 판정하려면 이게 있어야 한다. */
        String inputQuestion,
        LocalDateTime workflowStart,
        LocalDateTime workflowEnd,
        String workflowStatus,
        /**
         * 무슨 종류의 턴인가 ({@link com.daquv.quvi.entity.WorkflowType}). 화면이 "결과가 없다" 를
         * 어떻게 설명할지가 여기서 갈린다 — 보고서 작업 턴은 애초에 답을 내놓는 자리가 아니다.
         */
        String workflowType,
        String profile,
        String sqlAttempts,
        List<NodeDto> nodes,
        /** 실행 기록이 뜻하는 것(버려진 LLM 호출·시도의 주인 Node·받은 표·답의 표·실패 지점) — 화면이 다시 해석하지 않는다. */
        TraceReading reading,
        /** error 로 끝난 발화의 사유. 사유 기록이 없는 옛 발화·실패가 아닌 발화는 null. */
        WorkflowFailure failure,
        /** 이 발화가 하위로 띄워진 것이면 그 부모. 아니면 null. */
        ParentDto parent,
        /** 이 발화가 띄운 하위 발화, 시작 순. 없으면 빈 목록. */
        List<ChildDto> children,
        /** 이 Workflow 가 Support Call 이고 대상 turn 이 있으면 그 대상. 아니면 null. */
        SubjectDto supportOf,
        /** 이 turn 을 대상으로 부른 Support Call, 시작 순. 요청자가 열 수 있는 것만. 없으면 빈 목록. */
        List<SupportCallDto> supportCalls,
        /** 이 turn 이 돈 Effort Preset. 단계 없이 돌았으면 null. */
        String effortPreset,
        /** 이 turn 을 연 요청의 접속 IP. 요청 없이 열렸거나 기록 전의 turn 은 null. */
        String clientIp,
        /** 이 turn 을 연 요청의 채널(web·api·mcp 등). clientIp 와 같은 때 null. */
        String channel,
        /**
         * 가장 늦은 시도의 조립 기록이 적은 건너뛴 node(node 종류 이름 → 사유 wire 값). 종료 기록까지 못 왔거나 조립 기록이
         * 없거나 모르는 판이면 null — 빈 map 은 "건너뛴 node 없음" 이다.
         */
        Map<String, String> nodeSkips,
        /** 이 turn 의 실행 단계가 아닌 기록(조립·검색·turn 끝 체크포인트), 기록 시각 순. 본문은 {@code field} 로 따로 읽는다. */
        List<RecordDto> records,
        /** 그 단계로 질문에 답하는 node 마다 건 생각 수준. 단계 없이 돌았거나 기록 전의 turn 이면 null. */
        List<NodeEffort> nodeEfforts) {

    public WorkflowTraceDto {
        children = children == null ? List.of() : children;
        supportCalls = supportCalls == null ? List.of() : supportCalls;
        records = records == null ? List.of() : records;
    }

    /** @param kind {@code TurnRecords.Kind} 이름 */
    public record RecordDto(String field, String kind, LocalDateTime recordedAt) {}

    /** @param relation {@code SupportCallRecorder.Relation} 이름 */
    public record SubjectDto(String workflowId, String relation) {}

    /** @param tokenUsage 그 호출의 첫 Generation 이 남긴 JSON 그대로. 없으면 null */
    public record SupportCallDto(String workflowId, String relation, String nodeName, String workflowStatus,
                                 LocalDateTime workflowStart, LocalDateTime workflowEnd, String tokenUsage) {}

    public record ParentDto(String workflowId) {}

    public record ChildDto(String workflowId, String inputQuestion,
                           String workflowStatus, LocalDateTime workflowStart, LocalDateTime workflowEnd) {}

    /** @param afterTurn turn 이 답한 뒤 그 turn 을 읽은 호출의 node — turn 의 소요·토큰에 들어가지 않는다 */
    public record NodeDto(
            String nodeId,
            String nodeName,
            String nodeStatus,
            LocalDateTime nodeStart,
            LocalDateTime nodeEnd,
            boolean hasState,
            boolean afterTurn,
            List<GenerationDto> generations) {
    }

    /**
     * {@code tokenUsage} 는 기록된 JSON 그대로다 — 사람이 읽을 문장으로 바꾸는 건 화면 몫이다.
     *
     * @param failureCategory 실패한 호출이 무엇으로 끝났는지({@link WorkflowFailure} 의 분류 이름). 성공했거나 분류가 없는
     *                        실패, 이 기록 전의 호출은 null
     */
    public record GenerationDto(
            String id,
            String model,
            String tokenUsage,
            LocalDateTime generationStart,
            LocalDateTime generationEnd,
            boolean hasPrompt,
            boolean hasOutput,
            String failureCategory) {
    }
}
