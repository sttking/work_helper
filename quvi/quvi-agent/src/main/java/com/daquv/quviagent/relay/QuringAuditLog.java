package com.daquv.quviagent.relay;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.BooleanIntegerConverter;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 감사 한 줄 — {@link AuditEntry} 의 칸 그대로.
 *
 * <p>invariant: append-only(setter 도 갱신 칸도 없다), 글 칸이 없다 — 도구 인자·결과는 크기로만 남는다.
 */
@Entity
@Table(name = "quring_audit_log")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAuditLog {

    @Id
    @Column(name = "audit_log_id", length = 36, nullable = false)
    private String auditLogId;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "logged_at", nullable = false)
    private LocalDateTime loggedAt;

    @Column(name = "session_id", length = 64)
    private String sessionId;

    @Column(name = "workflow_id", length = 64)
    private String workflowId;

    @Column(name = "actor", length = 100)
    private String actor;

    // 칸 이름이 action 이 아닌 것은 DBMS 마다 예약어 취급이 갈려서다.
    @Column(name = "verb", length = 64, nullable = false)
    private String verb;

    @Column(name = "target", length = 64)
    private String target;

    // 경계가 막지 않았는가 — 사람이 거절한 것과 도중에 실패한 것은 막힌 것이 아니다(BND-I6).
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "allowed", nullable = false)
    private boolean allowed;

    @Column(name = "confirmation_id", length = 64)
    private String confirmationId;

    @Column(name = "reason", length = 64)
    @StoredCodes(value = {},
            unread = "기록으로만 보인다")
    private String reason;

    @Column(name = "arg_bytes")
    private Integer argBytes;

    @Column(name = "result_bytes")
    private Integer resultBytes;

    // 사람의 권한으로 도구를 부른 앱 — actor 는 그 사람이다.
    @Column(name = "app_id", length = 64)
    private String appId;

    // quvi-data 의 Audit Log 와 잇는 열쇠 — 그 호출이 실어 보낸 token 의 jti 와 X-Request-Id 로 보낸 호출 id.
    @Column(name = "token_id", length = 64)
    private String tokenId;

    @Column(name = "call_id", length = 64)
    private String callId;

    // 무엇에 따라 돌았거나 막혔는가(BND-C1) — 이 칸이 생기기 전의 줄은 비어 있다.
    @Column(name = "basis", length = 64)
    @StoredCodes(value = {"limit", "app", "product", "person", "allowance", "rule"},
            unread = "적힌 글자 그대로 보인다")
    private String basis;

    // 그 순간의 Limit Version — 근거를 적는 줄에만 있다.
    @Column(name = "limit_version")
    private Long limitVersion;

    @Builder
    QuringAuditLog(String auditLogId, LocalDateTime loggedAt, String sessionId, String workflowId, String actor,
                     String verb, String target, boolean allowed, String confirmationId, String reason, Integer argBytes,
                     Integer resultBytes, String appId, String tokenId, String callId, String basis, Long limitVersion) {
        this.auditLogId = auditLogId;
        this.loggedAt = loggedAt;
        this.sessionId = sessionId;
        this.workflowId = workflowId;
        this.actor = actor;
        this.verb = verb;
        this.target = target;
        this.allowed = allowed;
        this.confirmationId = confirmationId;
        this.reason = reason;
        this.argBytes = argBytes;
        this.resultBytes = resultBytes;
        this.appId = appId;
        this.tokenId = tokenId;
        this.callId = callId;
        this.basis = basis;
        this.limitVersion = limitVersion;
    }

    /** {@link AuditEntry} 의 문자 칸은 생성자에서 이미 이름꼴로 접혀 64자를 넘지 않는다. */
    static QuringAuditLog of(AuditEntry e, Long limitVersion) {
        Instant at = e.at() == null ? Instant.now() : e.at();
        return QuringAuditLog.builder()
                .auditLogId(UUID.randomUUID().toString())
                .loggedAt(LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                .sessionId(e.sessionId())
                .workflowId(e.workflowId())
                .actor(e.actor())
                .verb(e.action().name())
                .target(e.tool())
                .allowed(!e.blocked())
                .confirmationId(e.confirmationId())
                .reason(e.code())
                .argBytes(e.argBytes())
                .resultBytes(e.resultBytes())
                .appId(e.app())
                .tokenId(e.tokenId())
                .callId(e.callId())
                .basis(e.basis() == null ? null : e.basis().word())
                .limitVersion(limitVersion)
                .build();
    }
}
