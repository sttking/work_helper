package com.daquv.quvi.dto.issue;

/**
 * {@code reason} 은 COMPLETED(기본)·NOT_PLANNED. {@code comment} 가 있으면 닫기 전에 댓글로 남는다.
 * {@code viaAgent} 는 agent 가 세운 수정 카드를 사람이 눌러 닫았는가다.
 */
public record IssueCloseRequest(String reason, String comment, Boolean viaAgent) {

    public IssueCloseRequest(String reason, String comment) {
        this(reason, comment, null);
    }
}
