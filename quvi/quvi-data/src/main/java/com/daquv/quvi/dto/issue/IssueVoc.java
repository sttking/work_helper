package com.daquv.quvi.dto.issue;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 신고 Issue 의 몸 — 누가 어느 발화에 남겼나. text store 의 {@code ISSUE/voc} 에 JSON 으로 산다. 신고 사유와 내용은 Issue
 * 본문이다.
 *
 * <p>{@code utterance} 는 신고 시점의 질문·답·실행 SQL 이다 — 고객 데이터라 밖으로 나가는 알림에 싣지 않는다.
 * {@code sessionId} 는 리포트 화면에서 낸 신고면 비어 있다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record IssueVoc(Long vocId, String reporterId, String workflowId, String sessionId, String utterance) {
}
