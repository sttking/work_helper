package com.daquv.quvi.dto.announcement;

/**
 * 지금 떠 있는 배포 공지 — 모든 화면의 배너가 받는 모양.
 *
 * <p>계약: {@code updatedAt} 은 화면이 "이 공지를 닫았는가" 를 기억하는 키다 — 문구를 고치면
 * 바뀌어야 닫았던 사람에게 다시 뜬다.
 *
 * <p>계약: {@code expiresAt} 은 ISO-8601 instant 이고 null 이면 내릴 때까지 떠 있다. 지난 공지는
 * quvi-data 가 조회에서 빼므로 화면이 받는 것은 언제나 아직 유효한 공지다 — 화면은 떠 있는 동안 그 시각이
 * 오면 스스로 내리기만 한다.
 */
public record AnnouncementDto(String message, String level, String expiresAt, String updatedAt,
                              String updatedBy) {
}
