package com.daquv.quvi.chat.dto;

/** 한 번의 잘라내기가 걷어낸 양 — 화면은 이 수로 접힌 줄의 문구를 만든다. */
public record ChatRetractionDto(String sessionId, int retractedMessages, int retractedTurns) {
}
