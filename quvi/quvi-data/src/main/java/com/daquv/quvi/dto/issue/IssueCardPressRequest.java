package com.daquv.quvi.dto.issue;

/** 다시 열기·연결 떼기의 body — 화면은 보내지 않는다. {@code viaAgent} 는 agent 가 세운 수정 카드를 사람이 눌렀는가다. */
public record IssueCardPressRequest(Boolean viaAgent) {
}
