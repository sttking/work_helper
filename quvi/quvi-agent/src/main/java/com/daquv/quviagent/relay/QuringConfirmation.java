package com.daquv.quviagent.relay;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedtime.DatabaseClock;
import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JavaType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 쓰기 확인 한 줄. 글이 없다 — 도구 이름과 요약의 크기뿐이다. 시각은 DB 가 적는다(저장소의 문장이 쓴다).
 */
@Entity
@Table(name = "quring_confirmation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringConfirmation {

    @Id
    @Column(name = "confirmation_id", length = 64, nullable = false)
    private String confirmationId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "workflow_id", length = 64, nullable = false)
    private String workflowId;

    @Column(name = "owner_id", length = 255)
    private String ownerId;

    @Column(name = "tool", length = 255, nullable = false)
    private String tool;

    @Column(name = "summary_bytes", nullable = false)
    private int summaryBytes;

    @Column(name = "status", length = 16, nullable = false)
    @StoredCodes(value = {"waiting", "approved", "rejected", "expired", "cancelled", "done"},
            unread = "승인되지 않은 것으로 읽는다")
    private String status;

    @Column(name = "created_at", nullable = false)
    @JavaType(DatabaseClock.class)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    @JavaType(DatabaseClock.class)
    private LocalDateTime expiresAt;

    @Column(name = "decided_by", length = 255)
    private String decidedBy;

    @Column(name = "decided_at")
    @JavaType(DatabaseClock.class)
    private LocalDateTime decidedAt;
}
