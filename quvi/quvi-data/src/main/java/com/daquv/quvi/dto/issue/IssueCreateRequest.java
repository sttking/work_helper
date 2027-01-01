package com.daquv.quvi.dto.issue;

import java.util.List;

/**
 * {@code dueDate} 는 yyyy-MM-dd. {@code viaAgent} 는 agent 가 세운 초안 카드를 사람이 눌러 만든 것인가다. {@code draftId} 는 그
 * 카드의 식별자 — 같은 카드로 두 번 만들지 못하게 한다(다시 연 대화의 카드는 누르기 전 모양으로 다시 선다).
 */
public record IssueCreateRequest(String title, String body, String kind, String assigneeId, String dueDate,
                                 List<IssueLinkRequest> links, Boolean viaAgent, String draftId) {

    /**
     * agent 가 초안 카드를 세우기 전에 검사할 내용. {@code draftId} 가 없어 만들기에 넘기면 거절된다 — 카드 식별자는 카드를 세울 때
     * 매긴다.
     */
    public static IssueCreateRequest fromAgent(String title, String body, String kind, String assigneeId,
                                               String dueDate, List<IssueLinkRequest> links) {
        return new IssueCreateRequest(title, body, kind, assigneeId, dueDate, links, true, null);
    }
}
