package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Workflow 한 줄. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_workflow")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringWorkflow {

    @Id
    @Column(name = "workflow_id", length = 64, nullable = false)
    private String workflowId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "workflow_seq", nullable = false)
    private int workflowSeq;

    @Column(name = "workflow_type", length = 16, nullable = false)
    // schema-overlap: 옛 버전은 JOINED 줄을 말로도 턴으로도 세지 않는다 — 도는 턴에 보탠 말이 지금처럼 턴의 자리에 설 뿐이다
    @StoredCodes(value = {"AGENT", "POSTED", "NOTICE", "JOINED"},
            unread = "에이전트의 턴이 아닌 말로 읽는다")
    private String workflowType;

    @Column(name = "parent_workflow_id", length = 64)
    private String parentWorkflowId;

    @Column(name = "user_id", length = 255)
    private String userId;

    @Column(name = "workflow_status", length = 32, nullable = false)
    @StoredCodes(value = {"running", "interrupted", "completed", "failed", "error"},
            unread = "실패로 읽는다")
    private String workflowStatus;

    @Column(name = "workflow_start", nullable = false)
    private LocalDateTime workflowStart;

    @Column(name = "workflow_end")
    private LocalDateTime workflowEnd;

    @Column(name = "owner_instance", length = 64)
    private String ownerInstance;

    @Column(name = "owner_boot_id", length = 64)
    private String ownerBootId;

    @Column(name = "interrupted_reason", length = 32)
    @StoredCodes(value = {"owner_lost", "restarted"},
            unread = "저절로 이어지지 않는다")
    private String interruptedReason;

    @Column(name = "failure_category", length = 64)
    private String failureCategory;

    @Column(name = "visibility", length = 16)
    @StoredCodes(value = {"session", "requester"},
            unread = "요청자에게만 보인다")
    private String visibility;

    @Column(name = "retracted_at")
    private LocalDateTime retractedAt;

    // 질문만 남기고 물러났다 — 이 말(스트림 id)부터 아래가 접힌다. retractedAt 이 있고 이것이 비었으면 통째로 물러났다.
    @Column(name = "retracted_from", length = 64)
    private String retractedFrom;

    // 끝난 질문이 분석을 묻는가(not_analysis | analysis) — 판정하지 않았거나 정하지 못했으면 비어 있다.
    @Column(name = "analysis_intent", length = 32)
    private String analysisIntent;

    // 끝난 질문의 시작 질문 평가(JSON) — 평가하지 않았거나 정하지 못했거나 칸에 들지 않으면 비어 있다.
    @Column(name = "starter_rating", length = SessionStore.STARTER_RATING_MAX_BYTES)
    private String starterRating;

    // 이 턴을 연 Conversation Trigger — 사람이 친 턴은 비어 있다. 턴이 설 때 한 번 적힌다.
    @Column(name = "trigger_id")
    private Long triggerId;

    // 사람의 말이 아닌 것이 연 턴(SubSessionStore.STARTED_BY_*) — 사람이 연 턴과 트리거가 연 턴은 비어 있다. 턴이 설 때 한 번 적힌다.
    @Column(name = "started_by", length = 16)
    @StoredCodes(value = {"default_chat", "report", "restart", "call"},
            unread = "사람의 말이 아닌 턴으로 읽는다")
    private String startedBy;

    // 방의 말을 고친 때·회수한 때. 회수한 말은 줄만 남고 글과 파일이 없다.
    @Column(name = "edited_at")
    private LocalDateTime editedAt;

    @Column(name = "recalled_at")
    private LocalDateTime recalledAt;

    // 방의 답장이 가리키는 말의 id — 원본의 글은 담지 않는다. 원본이 지워져도 남는다.
    @Column(name = "reply_to_id", length = 64)
    private String replyToId;

    // 이 턴의 기록이 담은 마지막 오케스트레이터 이벤트의 자리(EventPosition) — 번호로 읽지 않은 턴은 셋 다 비어 있다. 줄 전체를 저장하는 곳이
    // 옛 값으로 되돌리지 않게 QuringWorkflowRepository 의 UPDATE 만 쓴다.
    @Column(name = "orchestrator_life", length = 64, insertable = false, updatable = false)
    private String orchestratorLife;

    @Column(name = "orchestrator_turn", length = 64, insertable = false, updatable = false)
    private String orchestratorTurn;

    @Column(name = "orchestrator_seq", insertable = false, updatable = false)
    private Long orchestratorSeq;

    @Builder
    QuringWorkflow(String workflowId, String sessionId, int workflowSeq, String workflowType, String workflowStatus,
                     LocalDateTime workflowStart, String ownerInstance, String ownerBootId, String userId,
                     String visibility, Long triggerId, String startedBy, String replyToId) {
        this.workflowId = workflowId;
        this.sessionId = sessionId;
        this.workflowSeq = workflowSeq;
        this.workflowType = workflowType;
        this.workflowStatus = workflowStatus;
        this.workflowStart = workflowStart;
        this.ownerInstance = ownerInstance;
        this.ownerBootId = ownerBootId;
        this.userId = userId;
        this.visibility = visibility;
        this.triggerId = triggerId;
        this.startedBy = startedBy;
        this.replyToId = replyToId;
    }
}
