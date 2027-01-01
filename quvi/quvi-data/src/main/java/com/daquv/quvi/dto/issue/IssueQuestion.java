package com.daquv.quvi.dto.issue;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import com.daquv.quvi.dto.agent.UserQuestion;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 질문 Issue 의 몸 — 선택지로 답하는 질문 하나와 그 근거, 받은 답. text store 의 {@code ISSUE/question} 에 JSON 으로 산다.
 *
 * <p>{@code source} 는 질문을 연 쪽 — {@code QUVI_BOT}, 또는 옛 무인 Survey 가 연 질문이면 {@code SURVEY}(이미 저장된 것에만 남는다) — 이고 {@code runId} 는
 * 그 실행의 workflowId 다 — MCP 로 연 질문이면 부른 agent 가 밝힌 자기 turn 의 것이고, 밝히지 않았으면 null 이다. {@code answer} 는 답하기 전엔 null 이다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record IssueQuestion(String source, String runId, String target, String header, String question,
                            List<UserQuestion.Option> options, boolean multiSelect, Evidence evidence,
                            Answer answer) {

    /**
     * 근거 — 질문을 연 쪽이 돌린 집계 SQL 과 그 결과 몇 줄. 계약: 결과는 집계이고 원본 행이 아니다.
     *
     * <p>{@code verdict} 는 행이 가려진 판정({@code OPERATOR}·{@code CUSTOMER})이다. 여는 쪽이 보낸 값은 버리고 저장하는 자리가
     * 적는다. null 이면 모른다 — 이 칸이 생기기 전에 연 질문이다.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Evidence(String sql, List<String> columns, List<List<String>> rows, String note, String verdict) {
    }

    /**
     * 받은 답. {@code labels} 는 고른 선택지(없을 수 있다), {@code text} 는 자유 답이다. {@code branchVersionId} 는 답한 사람이 고른
     * Branch 이고 고르지 않았으면 null 이다. {@code workflowId} 는 그 답으로 돈 agent run — 그런 run 이 있던 때의 답에만 있다.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Answer(List<String> labels, String text, String answeredBy, LocalDateTime answeredAt,
                         Long branchVersionId, String workflowId) {

        public Answer withRun(Long branch, String workflow) {
            return new Answer(labels, text, answeredBy, answeredAt, branch, workflow);
        }
    }

    /** 질문을 target 으로 가를 때 견주는 꼴 — 공백·대소문자를 가리지 않는다. */
    public static String targetKey(String target) {
        return target == null ? "" : target.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    public IssueQuestion withAnswer(Answer a) {
        return new IssueQuestion(source, runId, target, header, question, options, multiSelect, evidence, a);
    }
}
