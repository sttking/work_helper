package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * API 호출 Trigger 가 turn 을 시작한 기록 — 시작마다 한 행이고, 발화 간격과 Universe 의 시간당 상한을 그 행들의 한 시간 창으로 센다.
 * API 한도를 건 Universe 에서만 쌓는다. 한 시간이 지난 행은 발화를 기록할 때 범위로 지운다. Trigger·Universe 를 지우는 쪽이 함께
 * 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_conversation_trigger_fire")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class ConversationTriggerFire {

    // 그 발화가 연 run 의 id — 시작하지 못한 시도의 기록을 이것으로 거둔다.
    @Id
    @Column(name = "run_id", length = 36, nullable = false)
    private String runId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "trigger_id", length = 36, nullable = false)
    private String triggerId;

    // DB 시각 — 창은 DB 의 current_timestamp 로만 센다.
    @Column(name = "fired_at", nullable = false)
    private LocalDateTime firedAt;
}
