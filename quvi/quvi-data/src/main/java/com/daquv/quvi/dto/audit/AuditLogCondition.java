package com.daquv.quvi.dto.audit;

import com.daquv.quvi.service.audit.AuditActionKind;

import java.time.LocalDate;

/**
 * Audit Log 를 거르는 조건. 칸마다 null 이면 그 축으로 거르지 않는다.
 *
 * <p>{@code target} 은 대상과 요청 요약 양쪽에서 찾는 조각이다 — 이름을 못 읽은 줄은 경로나 workflowId 만
 * 대상에 앉고 항목은 인자(요청 요약)에 있다. {@code from}·{@code to} 는 양끝을 포함하는 날짜다.
 * {@code actionPrefix} 는 Action 이 이 글자로 시작하는 줄만 남긴다(MCP Gateway 화면의 {@code tool.}).
 * {@code channel} 을 고르면 요청 없이 남은 줄(채널이 빈 줄)은 빠진다.
 * {@code universe} 는 읽는 사람의 Universe 로 좁힌 범위다 — null 이면 배포 전체.
 * {@code changesOrBlocked} 는 바꾼 갈래의 줄과 막힌 줄만 남긴다({@link AuditActionKind#isChange}).
 * {@code tokenId}·{@code requestId} 는 그 값과 똑같은 줄만 — quring 의 줄이 든 token id·호출 id 로 이 기록의 줄을 찾는다.
 */
public record AuditLogCondition(
        String actor,
        AuditActionKind actionKind,
        String target,
        LocalDate from,
        LocalDate to,
        Boolean allowed,
        String actionPrefix,
        String channel,
        boolean changesOrBlocked,
        UniverseScope universe,
        String tokenId,
        String requestId) {

    public AuditLogCondition(String actor, AuditActionKind actionKind, String target, LocalDate from, LocalDate to,
                             Boolean allowed, String actionPrefix) {
        this(actor, actionKind, target, from, to, allowed, actionPrefix, null, false, null);
    }

    public AuditLogCondition(String actor, AuditActionKind actionKind, String target, LocalDate from, LocalDate to,
                             Boolean allowed, String actionPrefix, String channel, boolean changesOrBlocked,
                             UniverseScope universe) {
        this(actor, actionKind, target, from, to, allowed, actionPrefix, channel, changesOrBlocked, universe, null, null);
    }

    /** 갈래로 거르는 두 조건(Action kind·바뀐 것·막힌 것)을 뺀 것 — 갈래별 건수가 이것으로 선다. */
    public AuditLogCondition withoutKind() {
        return new AuditLogCondition(actor, null, target, from, to, allowed, actionPrefix, channel, false, universe,
                tokenId, requestId);
    }

    public AuditLogCondition within(UniverseScope scope) {
        return new AuditLogCondition(actor, actionKind, target, from, to, allowed, actionPrefix, channel, changesOrBlocked,
                scope, tokenId, requestId);
    }

    /**
     * 행위자나 대상이 이 Universe 의 사람인 줄만. {@code universeId} 가 null 이면(읽는 사람의 Universe 를 모르면)
     * 한 줄도 없다 — "모르면 전부" 로 새면 다른 Universe 의 기록이 보인다. {@code includesUnassigned} 는 배정이 빈
     * 사람까지 넣는다 — 그들은 배포 기본 Universe 에 선다.
     */
    public record UniverseScope(Long universeId, boolean includesUnassigned) {}
}
