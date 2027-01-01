package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 트리거가 대상 하나에 쥔 대화 — (트리거, 대상 열쇠 값)마다 하나(유일 키). 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_trigger_target")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
class QuringTriggerTarget extends InsertedRow<Long> {

    @Id
    @Column(name = "target_id", nullable = false)
    private Long targetId;

    @Column(name = "trigger_id", nullable = false)
    private Long triggerId;

    @Column(name = "target_key", length = 200, nullable = false)
    private String targetKey;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Override
    public Long getId() {
        return targetId;
    }
}
