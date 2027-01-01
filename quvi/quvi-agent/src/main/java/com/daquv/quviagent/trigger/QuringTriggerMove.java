package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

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

/**
 * quvi-data 의 Conversation Trigger 하나를 옮긴 결과 한 줄 — 옛 id 마다 하나라, 이관이 몇 번 돌아도 한 트리거는 한 번만 옮겨진다.
 * 옮기지 않은 것({@link Outcome#LEFT})도 까닭과 함께 남는다. 시각은 UTC 벽시계다.
 */
@Entity
@Table(name = "quring_trigger_move")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
class QuringTriggerMove extends InsertedRow<Long> {

    /** 저장된 값이라 이름을 바꾸지 않는다. */
    enum Outcome {
        /** 새 트리거가 됐다. */
        MOVED,
        /** 옮기지 않았다 — 원본은 quvi-data 에 그대로 있다. */
        LEFT,
        /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 옮긴 것으로 치지 않는다. */
        UNREAD
    }

    @Id
    @Column(name = "move_id", nullable = false)
    private Long moveId;

    @Column(name = "legacy_id", length = 36, nullable = false)
    private String legacyId;

    @Column(name = "universe_id")
    private Long universeId;

    @Column(name = "legacy_name", length = 200)
    private String legacyName;

    @Column(name = "owner_id", length = 100)
    private String ownerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 16, nullable = false)
    private Outcome outcome;

    @Column(name = "trigger_id")
    private Long triggerId;

    @Column(name = "reason", length = 1000)
    private String reason;

    @Column(name = "left_out", length = 1000)
    private String leftOut;

    @Column(name = "moved_at", nullable = false)
    private LocalDateTime movedAt;

    @Override
    public Long getId() {
        return moveId;
    }
}
