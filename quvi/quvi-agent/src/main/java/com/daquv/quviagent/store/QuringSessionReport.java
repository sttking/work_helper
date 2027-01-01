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

/** 기본 채팅에 전할 것 하나 — 기본 채팅이 시킨 턴의 결과이거나 그 턴이 사람에게 물은 질문이다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_session_report")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSessionReport {

    static final String RUNNING = "running";
    static final String READY = "ready";
    static final String DELIVERED = "delivered";
    static final String DROPPED = "dropped";

    /** 질문의 id 자리에 서는 글 — 스트림 id 가 될 수 없다. IDLE·HELD 는 그 턴으로 멈춘 대화를 두고 앱이 하는 말이다. */
    static final String IDLE = "$idle";
    static final String HELD = "$held";
    /** 맡기지 않은 턴의 답 — 그 대화를 끝내기 전에 전한다. 맡긴 턴의 줄과 섞이지 않게 따로 선다. */
    static final String ANSWER = "$answer";

    @Id
    @Column(name = "report_id", length = 255, nullable = false)
    private String reportId;

    @Column(name = "parent_session_id", length = 255, nullable = false)
    private String parentSessionId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "workflow_id", length = 64, nullable = false)
    private String workflowId;

    // 사람에게 물은 질문의 스트림 id, 또는 IDLE·HELD·ANSWER. 맡긴 턴의 결과면 null.
    @Column(name = "question_id", length = 64)
    private String questionId;

    @Column(name = "report_status", length = 16, nullable = false)
    @StoredCodes(value = {"running", "ready", "delivered", "dropped"},
            unread = "전할 것으로 읽지 않는다")
    private String reportStatus;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "ready_at")
    private LocalDateTime readyAt;

    @Column(name = "delivered_at")
    private LocalDateTime deliveredAt;

    @Column(name = "delivered_workflow_id", length = 64)
    private String deliveredWorkflowId;

    @Builder
    QuringSessionReport(String parentSessionId, String sessionId, String workflowId, String questionId,
                        String reportStatus, LocalDateTime createdAt, LocalDateTime readyAt) {
        this.reportId = idOf(workflowId, questionId);
        this.parentSessionId = parentSessionId;
        this.sessionId = sessionId;
        this.workflowId = workflowId;
        this.questionId = questionId;
        this.reportStatus = reportStatus;
        this.createdAt = createdAt;
        this.readyAt = readyAt;
    }

    static String idOf(String workflowId, String questionId) {
        return questionId == null ? workflowId : workflowId + ":" + questionId;
    }
}
