package com.daquv.quvi.dto.issue;

/** {@code viaAgent} 는 agent 가 세운 수정 카드를 사람이 눌러 단 연결인가다 — 만들기의 연결 목록에서는 쓰이지 않는다. */
public record IssueLinkRequest(String type, String refId, String label, Boolean viaAgent) {

    public IssueLinkRequest(String type, String refId, String label) {
        this(type, refId, label, null);
    }
}
