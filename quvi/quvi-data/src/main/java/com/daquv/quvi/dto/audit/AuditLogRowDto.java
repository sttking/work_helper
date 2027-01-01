package com.daquv.quvi.dto.audit;

import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.service.audit.AuditActionKind;

import java.time.LocalDateTime;

/** Audit Log 한 줄이 화면으로 나가는 모양. */
public record AuditLogRowDto(
        Long auditLogId,
        LocalDateTime loggedAt,
        String actor,
        String action,
        AuditActionKind actionKind,
        String target,
        boolean allowed,
        String reason,
        String requestSummary,
        String clientIp,
        String channel,
        String requestId,
        String userAgent,
        String tokenId,
        String actingClient) {

    public static AuditLogRowDto of(AuditLog row) {
        return new AuditLogRowDto(row.getAuditLogId(), row.getLoggedAt(), row.getActor(),
                row.getAction(), AuditActionKind.of(row.getAction(), row.getRequestSummary()), row.getTarget(), row.isAllowed(), row.getReason(),
                row.getRequestSummary(), row.getClientIp(), row.getChannel(), row.getRequestId(), row.getUserAgent(),
                row.getTokenId(), row.getActingClient());
    }
}
