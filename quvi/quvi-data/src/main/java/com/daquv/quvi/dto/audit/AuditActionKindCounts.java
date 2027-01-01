package com.daquv.quvi.dto.audit;

import com.daquv.quvi.service.audit.AuditActionKind;

import java.util.Map;

/** 조건에 맞는 Audit Log 의 Action kind 별 줄 수. 막힌 줄은 {@code blockedByKind} 에 한 번 더 센다. */
public record AuditActionKindCounts(Map<AuditActionKind, Long> byKind, Map<AuditActionKind, Long> blockedByKind) {

    public long blocked() {
        return blockedByKind.values().stream().mapToLong(Long::longValue).sum();
    }

    /** {@code kind} 가 null 이면 모든 갈래. */
    public long total(AuditActionKind kind) {
        return kind == null ? byKind.values().stream().mapToLong(Long::longValue).sum() : of(byKind, kind);
    }

    /** 바뀐 것·막힌 것 범위의 줄 수 — 바꾼 갈래는 전부, 나머지 갈래는 막힌 줄만. {@code kind} 가 null 이면 모든 갈래. */
    public long changesOrBlocked(AuditActionKind kind) {
        if (kind != null) {
            return kind.isChange() ? of(byKind, kind) : of(blockedByKind, kind);
        }
        long n = 0;
        for (AuditActionKind each : AuditActionKind.values()) {
            n += changesOrBlocked(each);
        }
        return n;
    }

    private static long of(Map<AuditActionKind, Long> counts, AuditActionKind kind) {
        return counts.getOrDefault(kind, 0L);
    }
}
