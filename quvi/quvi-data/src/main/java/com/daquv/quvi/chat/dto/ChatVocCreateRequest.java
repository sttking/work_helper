package com.daquv.quvi.chat.dto;

/**
 * 신고 등록 요청.
 *
 * <p>{@code universeId} 는 신고 시점 스냅샷이다 — 등록하는 사람이 지금 선 Universe 여야 하고, 신고자가 나중에 축을
 * 옮겨도 신고는 등록 당시 축의 운영자에게 남는다. 사유 분류는 여기 없다: 저장의 단일 진실은 {@code content} 안의 사유 줄이고,
 * 별도 키로 또 넣으면 두 벌 진실이 된다.
 *
 * <p>{@code userId} 는 비워도 되고, 채우면 등록하는 사람과 같아야 한다 — 신고자는 인증된 호출자다.
 */
public record ChatVocCreateRequest(String userId,
                                   Long universeId,
                                   String workflowId,
                                   String sessionId,
                                   String utteranceContents,
                                   String content) {
}
