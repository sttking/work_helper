package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Guardrail 규칙이 tool 인자나 결과에서 무언가를 잡은 기록 — 규칙당 한 줄.
 *
 * <p>계약: {@code preview} 는 가려진 조각이다. 원본을 담는 칸이 없고, 담는 쪽({@code GuardrailService})이 가린 뒤에 넣는다.
 */
@Entity
@Table(name = "quvi_guardrail_event")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GuardrailEvent {

    @Id
    @Column(name = "guardrail_event_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_guardrail_event")
    @SequenceGenerator(name = "seq_quvi_guardrail_event", sequenceName = "seq_quvi_guardrail_event", allocationSize = 1)
    private Long guardrailEventId;

    @Column(name = "occurred_at", nullable = false)
    private LocalDateTime occurredAt;

    @Column(name = "rule_id", length = 40, nullable = false)
    private String ruleId;

    @Column(name = "direction", length = 10, nullable = false)
    private String direction;

    @Column(name = "detector", length = 20, nullable = false)
    private String detector;

    @Column(name = "action", length = 10, nullable = false)
    private String action;

    /** Monitor 에서는 거짓 — 잡기만 하고 호출은 그대로 갔다. */
    @Column(name = "enforced", nullable = false)
    private boolean enforced;

    @Column(name = "surface", length = 50, nullable = false)
    private String surface;

    @Column(name = "tool", length = 200, nullable = false)
    private String tool;

    @Column(name = "actor", length = 100, nullable = false)
    private String actor;

    @Column(name = "preview", length = 400)
    private String preview;

    @Column(name = "false_positive", nullable = false)
    private boolean falsePositive;

    /** 호출한 사람의 Universe. Universe 가 없는 호출과 이 칸이 생기기 전의 이벤트는 null — System Admin 에게만 보인다. */
    @Column(name = "universe_id")
    private Long universeId;

    /** 잡은 규칙이 Universe 규칙이면 그 Universe, 배포 규칙이면 null. 규칙 id 는 두 층에서 겹칠 수 있다. */
    @Column(name = "rule_universe_id")
    private Long ruleUniverseId;
}
