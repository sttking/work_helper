package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.BooleanIntegerConverter;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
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

/**
 * 트리거의 발화 한 번 — 사건 하나({@code eventKey})에 한 줄이고, 그 줄을 먼저 넣은 쪽만 턴을 연다(유일 키). 시각은 UTC 벽시계다.
 */
@Entity
@Table(name = "quring_trigger_fire")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
class QuringTriggerFire extends InsertedRow<Long> {

    static final String TEXT_ENTITY = "trigger-fire";
    static final String TEXT_BLOCK = "block";

    @Id
    @Column(name = "fire_id", nullable = false)
    private Long fireId;

    @Column(name = "trigger_id", nullable = false)
    private Long triggerId;

    @Column(name = "event_key", length = 200, nullable = false)
    private String eventKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "fire_status", length = 16, nullable = false)
    private FireStatus status;

    @Column(name = "reason", length = 1000)
    private String reason;

    // 말을 넘기기 바로 앞에 적는다 — 턴 없이 이것만 있으면 턴이 섰을 수도 있다.
    @Column(name = "session_id", length = 255)
    private String sessionId;

    @Column(name = "workflow_id", length = 64)
    private String workflowId;

    // 대상 대화의 것만 — 어느 대상의 줄인가와 그 줄의 차례(작을수록 먼저).
    @Column(name = "target_key", length = 200)
    private String targetKey;

    // 이 사건이 대화에 주는 제목 — 줄에서 기다리는 동안 item 이 남지 않아 여기 적는다. 주는 것이 없으면 null.
    // 폭은 글자 상한(60)이 아니라 대화의 title 칸과 같다 — Oracle 은 바이트로 세어 한글 60자가 180바이트다.
    @Column(name = "session_title", length = 255)
    private String sessionTitle;

    // 대상이 끝났다는 사건 — 턴을 열지 않고 대상의 대화를 지운다. null 은 false 다.
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "target_ended")
    private Boolean targetEnded;

    @Column(name = "queue_no")
    private Long queueNo;

    @Column(name = "fired_at", nullable = false)
    private LocalDateTime firedAt;

    // 줄을 떠나 턴을 연 때. 줄에 서지 않은 발화는 비어 있다.
    @Column(name = "started_at")
    private LocalDateTime startedAt;

    // 대화를 열지 못한 횟수와 다시 여는 때 — 턴이 설 수 있었던 실패는 세지 않고 끝난다. 다시 열 것이 아니면 retry_at 은 비어 있다.
    @Column(name = "open_failures")
    private Integer openFailures;

    @Column(name = "retry_at")
    private LocalDateTime retryAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    boolean ends() {
        return Boolean.TRUE.equals(targetEnded);
    }

    int failuresToOpen() {
        return openFailures == null ? 0 : openFailures;
    }

    /** 턴이 적히지 않은 발화의 턴이 섰을 수도 있는가 — 앞 버전이 열던 것은 말을 넘겼는지 적지 않아 {@code open_failures} 가 비어 있다. */
    boolean mayHaveStarted() {
        return sessionId != null || openFailures == null;
    }

    LocalDateTime turnSince() {
        return startedAt == null ? firedAt : startedAt;
    }

    @Override
    public Long getId() {
        return fireId;
    }
}
