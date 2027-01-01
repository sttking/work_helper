package com.daquv.quvi.chat.dto;

import java.util.List;
import java.util.Map;

/**
 * {@code turnElapsedMs} 는 그 대화에서 끝난 turn 의 workflowId → 소요 시간(ms, Trace 와 같은 시작~끝). 본문을 해석하지 않으니
 * 페이지의 답이 아니라 대화 전체의 것을 싣는다 — 답과 잇는 것은 본문을 아는 쪽이다. {@code myVocCounts} 는 같은 모양으로,
 * 읽는 사람이 그 대화의 turn 마다 남긴 VOC 건수다(남긴 turn 만 실린다).
 */
public record ChatMessagePageDto(List<ChatMessageDto> messages, long total, Map<String, Long> turnElapsedMs,
                                 Map<String, Long> myVocCounts) {
}
