package com.daquv.quviagent.remotedir;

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
 * One SSH session quring ran on a {@code password} domain with its kept account — who, from which device, for what, and how it
 * ended. What was sent in it is in {@code quring_text_store}; the output never is. Times are UTC wall clock.
 */
@Entity
@Table(name = "quring_domain_session")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringDomainSession extends InsertedRow<String> {

    @Id
    @Column(name = "session_id", length = 32, nullable = false)
    private String sessionId;

    @Column(name = "domain_name", length = 100, nullable = false)
    private String domainName;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "device", length = 128, nullable = false)
    private String device;

    /** {@code tool} — one PC call; {@code shell} and {@code files} — the person's own terminal and files pane. */
    // schema-overlap: 옛 버전은 이 칸을 읽지 않고 나이로만 지운다
    @Column(name = "session_kind", length = 16, nullable = false)
    @StoredCodes(value = {"tool", "shell", "files"},
            unread = "기록으로만 보인다")
    private String sessionKind;

    @Column(name = "call_id", length = 32)
    private String callId;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    /** Why it closed, or why it never opened (a refused host key, a failed login). */
    @Column(name = "end_reason", length = 256)
    private String endReason;

    QuringDomainSession(String sessionId, String domainName, String userId, String device, String sessionKind, String callId,
                        LocalDateTime startedAt) {
        this.sessionId = sessionId;
        this.domainName = domainName;
        this.userId = userId;
        this.device = device;
        this.sessionKind = sessionKind;
        this.callId = callId;
        this.startedAt = startedAt;
    }

    @Override
    public String getId() {
        return sessionId;
    }

    void end(LocalDateTime at, String reason) {
        this.endedAt = at;
        this.endReason = reason;
    }
}
