package com.daquv.quvi.dto.announcement;

/** chat 의 업데이트 내역 한 줄 — 업데이트 내역에 모이는 그룹의, 이미 올라간 공지. */
public record UpdateNoteDto(Long id, String groupName, String message, String startsAt) {
}
