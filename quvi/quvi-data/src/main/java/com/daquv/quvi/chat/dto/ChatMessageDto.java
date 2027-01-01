package com.daquv.quvi.chat.dto;

import java.time.LocalDateTime;

/**
 * {@code message} 는 본문 전체 — text store 조각을 이어 붙인 결과다.
 *
 * <p>{@code retractedAt} 이 채워진 행은 사용자가 그 지점부터 아래를 걷어낸 것이다. <b>여기서
 * 거르지 않는다</b> — 거를지 접어 보일지는 배포가 정하고(`retractedTrace` 자리), 운영자 판독은
 * 아예 거르지 않는다. 판정을 한 군데(화면)에 두려고 판정 재료만 싣는다.
 */
public record ChatMessageDto(Long messageId, String role, LocalDateTime createdAt, String message,
                             String retractedAt) {
}
