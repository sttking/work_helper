package com.daquv.quvi.dto.trace;

import java.time.LocalDateTime;

/** session 한 줄. {@code sessionQuestion} 과 {@code universeName} 은 session 행에 없어 따로 채워진다. */
public record TraceSessionDto(
        String sessionId,
        String userId,
        Long universeId,
        String universeName,
        LocalDateTime sessionStart,
        LocalDateTime sessionEnd,
        String sessionQuestion,
        String sessionStatus,
        LocalDateTime deletedAt,
        String deletedBy) {
}
