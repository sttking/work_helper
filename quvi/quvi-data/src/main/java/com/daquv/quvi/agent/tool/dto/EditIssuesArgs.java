package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * EditIssues 인자 — op 마다 받는 칸이 다르다(핸들러가 받지 않는 칸을 거절한다). 실리지 않은 칸은 그대로다. dueDate 는
 * yyyy-MM-dd. kind QUESTION 의 create 는 title 이 질문이다.
 *
 * @param confirm 확인 카드의 [적용] 만 실행으로 읽는다 — 답 op 와 commentId 를 준 comment 만 쓴다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditIssuesArgs(String op, Long id, String title, String body, String kind, String assigneeId,
                             Boolean unassign, String dueDate, Boolean clearDueDate, List<Link> links,
                             List<Long> unlinkIds, String state, String closeReason, List<String> labels, String text,
                             Long branchVersionId, Long commentId, Boolean remove, String target, String header,
                             List<UserQuestion.Option> options, Boolean multiSelect, IssueQuestion.Evidence evidence,
                             String said, Boolean confirm) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Link(String type, String refId, String label) {}
}
