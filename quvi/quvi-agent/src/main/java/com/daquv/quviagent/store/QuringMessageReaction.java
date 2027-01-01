package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 메시지 방(MSG-I12)과 에이전트 대화의 말에 사람이 단 이모지 공감 반응 한 줄. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_message_reaction")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringMessageReaction {

    @Id
    @Column(name = "reaction_id", length = 64, nullable = false)
    private String reactionId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "workflow_id", length = 64, nullable = false)
    private String workflowId;

    @Column(name = "entry_id", length = 64, nullable = false)
    private String entryId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "emoji", length = 64, nullable = false)
    private String emoji;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    QuringMessageReaction(String reactionId, String sessionId, String workflowId, String entryId, String userId,
                          String emoji, LocalDateTime createdAt) {
        this.reactionId = reactionId;
        this.sessionId = sessionId;
        this.workflowId = workflowId;
        this.entryId = entryId;
        this.userId = userId;
        this.emoji = emoji;
        this.createdAt = createdAt;
    }
}
