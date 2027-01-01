package com.daquv.quvi.dto.issue;

/**
 * 고칠 칸만 싣는다 — 실리지 않은 칸은 그대로다. 담당자·기한을 비우려면 {@code clearAssignee}·{@code clearDueDate} 를 켠다
 * (빈 문자열과 "안 보냄" 을 가르려는 것이다). {@code dueDate} 는 yyyy-MM-dd. {@code viaAgent} 는 agent 가 세운 수정 카드를
 * 사람이 눌러 고친 것인가다.
 */
public record IssueUpdateRequest(String title, String kind, String assigneeId, Boolean clearAssignee,
                                 String dueDate, Boolean clearDueDate, Boolean viaAgent) {

    public IssueUpdateRequest(String title, String kind, String assigneeId, Boolean clearAssignee,
                              String dueDate, Boolean clearDueDate) {
        this(title, kind, assigneeId, clearAssignee, dueDate, clearDueDate, null);
    }
}
