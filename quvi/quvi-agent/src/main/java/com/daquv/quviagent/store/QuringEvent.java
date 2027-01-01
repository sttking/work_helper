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

/** 저장된 스트림 사건 한 줄 — 쓰고 나면 바꾸지 않는다. 내용은 {@code targetId} 가 가리키는 줄에 있다. */
@Entity
@Table(name = "quring_event")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringEvent {

    static final String WORKFLOW_STARTED = "workflow.started";
    static final String WORKFLOW_COMPLETED = "workflow.completed";
    static final String MESSAGE_STARTED = "message.started";
    static final String MESSAGE_COMPLETED = "message.completed";
    static final String MESSAGE_SHARED = "message.shared";
    static final String NODE_SHARED = "node.shared";
    static final String NODE_STARTED = "node.started";
    static final String NODE_COMPLETED = "node.completed";
    /** 질문 고치기로 물린 자리 — {@code targetId} 가 가리키는 말부터 아래다. */
    static final String MESSAGES_RETRACTED = "messages.retracted";

    @Id
    @Column(name = "event_id", length = 36, nullable = false)
    private String eventId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "event_no", nullable = false)
    private long eventNo;

    @Column(name = "workflow_id", length = 64)
    private String workflowId;

    @Column(name = "event_type", length = 32, nullable = false)
    // schema-overlap: messages.retracted 를 모르는 옛 버전은 그 말을 물러난 모양으로 한 번 더 읽을 뿐이다 — 사건의 순번은 똑같이 센다.
    @StoredCodes(value = {"workflow.started", "workflow.completed", "message.started", "message.completed", "message.shared", "node.shared", "node.started", "node.completed", "messages.retracted"},
            unread = "공유도 완료도 아닌 사건으로 읽는다")
    private String eventType;

    @Column(name = "target_id", length = 64, nullable = false)
    private String targetId;

    @Column(name = "visibility", length = 16)
    @StoredCodes(value = {"session", "requester"},
            unread = "요청자에게만 보인다")
    private String visibility;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    QuringEvent(String eventId, String sessionId, long eventNo, String workflowId, String eventType, String targetId,
                  String visibility, LocalDateTime createdAt) {
        this.eventId = eventId;
        this.sessionId = sessionId;
        this.eventNo = eventNo;
        this.workflowId = workflowId;
        this.eventType = eventType;
        this.targetId = targetId;
        this.visibility = visibility;
        this.createdAt = createdAt;
    }

    /** 요청자만 보던 말·Node 를 Session 전체에 낸 사건인가. */
    static boolean isShare(String eventType) {
        return MESSAGE_SHARED.equals(eventType) || NODE_SHARED.equals(eventType);
    }
}
