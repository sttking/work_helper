package com.daquv.quviagent.pccall;

import java.io.Serializable;
import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.BooleanIntegerConverter;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 사람이 자기 PC 의 자리 하나를 연 것의 서버 사본(PCF-I19) — 앱이 알린 것이고, 어느 자리인지는 없다. {@code grantId} 는 앱이 지은 것이라 사람마다
 * 따로 센다. {@code sessionId} 가 null 이면 계속 허용이다. 시각은 UTC 벽시계다.
 */
@Entity
@Table(name = "quring_pc_grant")
@IdClass(QuringPcGrant.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringPcGrant {

    static final String WITHDRAWN = "withdrawn";
    static final String LAPSED = "lapsed";
    static final String NONE_KEPT = "none-kept";
    /** 배포가 그 기능이나 PC 의 것을 닫았다. */
    static final String CLOSED = "closed";
    /** 그 사람이 그 대화에서 나갔거나 그 대화를 지웠다. */
    static final String LEFT = "left";
    /** 앱이 끝냈다고 알렸다 — 나머지는 서버에서 끝난 것이라 앱도 끝내야 한다. */
    static final String BY_THE_APP = "app";

    @Id
    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Id
    @Column(name = "grant_id", length = 32, nullable = false)
    private String grantId;

    @Column(name = "session_id", length = 255)
    private String sessionId;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "changes", nullable = false)
    private boolean changes;

    @Column(name = "device", length = 128)
    private String device;

    @Column(name = "given_at", nullable = false)
    private LocalDateTime givenAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "end_reason", length = 32)
    // schema-overlap: closed·left 를 모르는 옛 버전도 BY_THE_APP 이 아닌 것은 모두 서버에서 끝난 것으로 다룬다.
    @StoredCodes(value = {WITHDRAWN, LAPSED, NONE_KEPT, CLOSED, LEFT, BY_THE_APP}, unread = "끝난 것으로만 읽는다")
    private String endReason;

    QuringPcGrant(String userId, String grantId, String sessionId, boolean changes, String device, LocalDateTime givenAt) {
        this.userId = userId;
        this.grantId = grantId;
        this.sessionId = sessionId;
        this.changes = changes;
        this.device = device;
        this.givenAt = givenAt;
    }

    void widen(boolean changes) {
        this.changes = changes;
    }

    /** 끝난 것은 다시 서지 않는다(BND-I4). */
    void end(String reason, LocalDateTime at) {
        if (endedAt == null) {
            this.endedAt = at;
            this.endReason = reason;
        }
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private String userId;
        private String grantId;
    }
}
