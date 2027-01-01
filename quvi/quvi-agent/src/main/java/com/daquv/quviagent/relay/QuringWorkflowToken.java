package com.daquv.quviagent.relay;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.daquv.quviagent.coordination.AgentInstance;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 턴 토큰 한 줄 — {@link WorkflowTokenStore.WorkflowRecord} 와 같은 모양. 해시만 있고 평문 토큰은 어떤 칸에도 없다. */
@Entity
@Table(name = "quring_workflow_token")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringWorkflowToken {

    @Id
    @Column(name = "token_hash", length = 64, nullable = false)
    private String tokenHash;

    @Column(name = "owner_id", nullable = false)
    private String ownerId;

    @Column(name = "session_id", nullable = false)
    private String sessionId;

    @Column(name = "workflow_id", nullable = false)
    private String workflowId;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** 토큰을 낸 프로세스의 쌍. */
    @Column(name = "owner_instance", length = 64)
    private String ownerInstance;

    @Column(name = "owner_boot_id", length = 64)
    private String ownerBootId;

    @Builder
    QuringWorkflowToken(String tokenHash, String ownerId, String sessionId, String workflowId,
                          LocalDateTime expiresAt, String ownerInstance, String ownerBootId) {
        this.ownerInstance = ownerInstance;
        this.ownerBootId = ownerBootId;
        this.tokenHash = tokenHash;
        this.ownerId = ownerId;
        this.sessionId = sessionId;
        this.workflowId = workflowId;
        this.expiresAt = expiresAt;
    }

    static QuringWorkflowToken of(WorkflowTokenStore.WorkflowRecord record, AgentInstance holder) {
        return QuringWorkflowToken.builder()
                .tokenHash(record.tokenHash())
                .ownerId(record.owner())
                .sessionId(record.sessionId())
                .workflowId(record.workflowId())
                .expiresAt(LocalDateTime.ofInstant(record.expiresAt(), ZoneOffset.UTC))
                .ownerInstance(holder == null ? null : holder.instanceId())
                .ownerBootId(holder == null ? null : holder.bootId())
                .build();
    }

    WorkflowTokenStore.WorkflowRecord toRecord() {
        return new WorkflowTokenStore.WorkflowRecord(tokenHash, ownerId, sessionId, workflowId,
                expiresAt.toInstant(ZoneOffset.UTC));
    }
}
