package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** 신청 사유와 결정 메모는 {@code quvi_text_store}(APPROVAL_REQUEST)에 산다 — 이 행은 짧은 사실만 든다. */
@Entity
@Table(name = "quvi_approval_request")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApprovalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_approval_request")
    @SequenceGenerator(name = "seq_quvi_approval_request", sequenceName = "seq_quvi_approval_request",
            allocationSize = 1)
    @Column(name = "approval_request_id", nullable = false)
    private Long approvalRequestId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_cd", nullable = false, length = 30)
    private ApprovalAction action;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_cd", nullable = false, length = 20)
    private ApprovalSource source;

    @Column(name = "requester_user_id", nullable = false, length = 100)
    private String requesterUserId;

    @Column(name = "workflow_id", nullable = false, length = 255)
    private String workflowId;

    @Column(name = "item_index", nullable = false)
    private int itemIndex;

    @Column(name = "requested_days", nullable = false)
    private int requestedDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_cd", nullable = false, length = 20)
    private ApprovalState state;

    /** 결정한 사람. 바깥 승인이면 그 시스템이 자기를 부른 이름이라 quvi 계정이 아닐 수 있다. */
    @Column(name = "decided_by", length = 200)
    private String decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "permit_until")
    private LocalDateTime permitUntil;

    @Column(name = "external_ref", length = 200)
    private String externalRef;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** 기다림이 한도를 넘은 PENDING 과 끝이 지난 APPROVED 가 만료다. */
    public ApprovalDisplayState displayState(LocalDateTime now, int pendingDays) {
        return switch (state) {
            case PENDING -> pendingExpired(now, pendingDays) ? ApprovalDisplayState.EXPIRED : ApprovalDisplayState.PENDING;
            case APPROVED -> permitLive(now) ? ApprovalDisplayState.APPROVED : ApprovalDisplayState.EXPIRED;
            case REJECTED -> ApprovalDisplayState.REJECTED;
            case CANCELED -> ApprovalDisplayState.CANCELED;
            case REVOKED -> ApprovalDisplayState.REVOKED;
        };
    }

    public boolean pendingExpired(LocalDateTime now, int pendingDays) {
        return !createdAt.plusDays(pendingDays).isAfter(now);
    }

    /** 끝이 비어 있으면 끝난 것으로 읽는다 — 실패는 닫는 쪽으로. */
    public boolean permitLive(LocalDateTime now) {
        return state == ApprovalState.APPROVED && permitUntil != null && permitUntil.isAfter(now);
    }
}
