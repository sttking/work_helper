package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Conversation Trigger 하나의 실행 상태 — Trigger 마다 한 행. 정의(이름·시각·질문)는 text_store 의 Universe 목록에 있다. 판정을
 * 적는 쓰기는 읽은 {@link #revision} 을 조건으로 건 UPDATE 한 문장이라 같은 행을 함께 고친 쪽 중 하나만 이기고, 끝을 받지 못한
 * turn 의 정리는 DB 시각을 조건으로 건 UPDATE 한 문장이다 — 둘 다 revision 을 올린다. 실패 사유 본문은 text_store
 * (CONVERSATION_TRIGGER, "{universeId}:{triggerId}", "lastErrorReason") 에 있다. Trigger·Universe 를 지우는 쪽이 함께 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_conversation_trigger_run")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConversationTriggerRun {

    @Id
    @Column(name = "trigger_id", length = 36, nullable = false)
    private String triggerId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    // 행을 고칠 때마다 1 씩 오른다. 사람의 저장도 올린다 — 그 사이 옛 정의를 읽은 판정이 이기지 못하게.
    @Column(name = "revision", nullable = false)
    private long revision;

    // 끝을 아직 받지 못한 turn. run_id 가 null 이면 도는 turn 이 없다.
    @Column(name = "run_id", length = 36)
    private String runId;

    @Column(name = "owner_instance_id", length = 255)
    private String ownerInstanceId;

    @Column(name = "owner_boot_id", length = 36)
    private String ownerBootId;

    // DB 시각 — 판정은 DB 의 current_timestamp 와만 견준다.
    @Column(name = "run_started_at")
    private LocalDateTime runStartedAt;

    @Column(name = "last_attempt_at")
    private LocalDateTime lastAttemptAt;

    @Column(name = "last_workflow_id", length = 255)
    private String lastWorkflowId;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_result", length = 20)
    private ConversationTriggerResult lastResult;

    @Column(name = "skipped_since_last_run", nullable = false)
    private int skippedSinceLastRun;

    @Column(name = "last_called_at")
    private LocalDateTime lastCalledAt;
}
