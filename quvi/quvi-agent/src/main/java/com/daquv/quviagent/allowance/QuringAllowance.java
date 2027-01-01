package com.daquv.quviagent.allowance;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 사람이 원격 서버의 명령 하나를 "다시 묻지 않기"로 승인한 것(RD-I6). 명령의 글은 두지 않는다 — 같은 명령인지는 {@code scopeHash} 가 가르고, 글은
 * 승인한 호출({@code callId})의 것이다. 시각은 UTC 벽시계다.
 */
@Entity
@Table(name = "quring_allowance")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAllowance extends InsertedRow<String> {

    @Id
    @Column(name = "allowance_id", length = 36, nullable = false)
    private String allowanceId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "server_name", length = 100, nullable = false)
    private String serverName;

    @Column(name = "host", length = 128, nullable = false)
    private String host;

    @Column(name = "device", length = 128)
    private String device;

    // 사람·대화·서버·시작 디렉토리·명령의 SHA-256.
    @Column(name = "scope_hash", length = 64, nullable = false)
    private String scopeHash;

    @Column(name = "call_id", length = 32, nullable = false)
    private String callId;

    @Column(name = "given_at", nullable = false)
    private LocalDateTime givenAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "end_reason", length = 32)
    // schema-overlap: closed·left 를 모르는 옛 버전도 ended_at 만 보고 끝난 것으로 다룬다 — 이 칸의 값으로 가르는 곳이 없다.
    @StoredCodes(value = {"withdrawn", "lapsed", "none-kept", "closed", "left"},
            unread = "끝난 것으로만 읽는다")
    private String endReason;

    QuringAllowance(String allowanceId, Scope scope, String device, String callId, LocalDateTime givenAt) {
        this.allowanceId = allowanceId;
        this.userId = scope.userId();
        this.sessionId = scope.sessionId();
        this.serverName = scope.server();
        this.host = scope.host();
        this.device = device;
        this.scopeHash = scope.hash();
        this.callId = callId;
        this.givenAt = givenAt;
    }

    @Override
    public String getId() {
        return allowanceId;
    }

    /** 끝난 것은 다시 서지 않는다(BND-I4). */
    void end(String reason, LocalDateTime at) {
        if (endedAt == null) {
            this.endedAt = at;
            this.endReason = reason;
        }
    }
}
