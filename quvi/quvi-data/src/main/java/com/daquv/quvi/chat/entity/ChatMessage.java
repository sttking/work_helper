package com.daquv.quvi.chat.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 사용자에게 보여준 발화 한 건. 본문은 여기 없다 — text store 의 {@code MESSAGE} 아래 있다.
 *
 * <p>session 의 주인은 {@code quvi_session} 이지만 FK 는 없다(참조무결성은 app 소유).
 */
@Entity(name = "QuviChatMessage")
@Table(name = "quvi_chat_message")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatMessage {

    @Id
    @Column(name = "message_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_chat_message")
    @SequenceGenerator(name = "seq_quvi_chat_message", sequenceName = "seq_quvi_chat_message",
            allocationSize = 1)
    private Long messageId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private ChatMessageRole role;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** null 이면 철회되지 않았다. 쓰기는 repository 의 조건부 UPDATE 로만 — 처음 철회한 시각이 남아야 한다. */
    @Column(name = "retracted_at")
    private LocalDateTime retractedAt;

    /**
     * 제 turn 이 시작된 뒤에야 기록된 여는 질문이 여는 turn 의 workflowId — 철회는 이 turn 의 시작부터 자른다. null 이면 발화
     * 시각부터 자른다. 지금은 Conversation Trigger 가 연 대화의 질문만 채운다.
     */
    @Column(name = "opens_turn_workflow_id", length = 255)
    private String opensTurnWorkflowId;

    @Builder
    public ChatMessage(String sessionId, ChatMessageRole role, String opensTurnWorkflowId) {
        this.sessionId = sessionId;
        this.role = role;
        this.opensTurnWorkflowId = opensTurnWorkflowId;
        this.createdAt = LocalDateTime.now();
    }
}
