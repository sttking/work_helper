package com.daquv.quvi.entity;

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
 * 사람이 남긴 신호 사건 한 건 — <b>일어난 일</b>이지 상태가 아니다.
 *
 * <p>invariant: append-only. 갱신이 없어 {@code updated_at} 이 없고, 지워지는 것은 Universe 해체 때
 * 그 Universe 의 행이 한꺼번에일 뿐이다. 이 행이 생겼다는 이유로 전이하는 verdict 도 없다. 승급은
 * 정책과 사람이 한다.
 *
 * <p>{@code workflowId} 는 turn 하나를 가리키지만 FK 는 없다(참조무결성은 app 소유).
 */
@Entity
@Table(name = "quvi_feedback_event")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SignalEvent {

    @Id
    @Column(name = "event_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_feedback_event")
    @SequenceGenerator(name = "seq_quvi_feedback_event", sequenceName = "seq_quvi_feedback_event",
            allocationSize = 1)
    private Long eventId;

    @Column(name = "workflow_id", nullable = false)
    private String workflowId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", length = 40, nullable = false)
    private SignalKind kind;

    /** null 은 사람이 아닌 발행지다. */
    @Column(name = "user_id", length = 100)
    private String userId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Builder
    public SignalEvent(SignalKind kind, String workflowId, Long universeId, String userId) {
        this.kind = kind;
        this.workflowId = workflowId;
        this.universeId = universeId;
        this.userId = userId;
        this.createdAt = LocalDateTime.now();
    }
}
