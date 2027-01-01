package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;

import lombok.*;

/**
 * 배포가 더한 Linear Probe Probe Template 하나 — agent 호출 하나의 messages 를 값 없이 자리표시로만 쓴 것과 그 프롬프트가 담은 종류. messages 는
 * text_store({@link TextStoreEntityType#LINEAR_PROBE_EXAMPLE}, entityId = id, field "messages")에 둔다. 표 이름은 Probe Template이 되기 전의
 * 것이다.
 */
@Entity
@Table(name = "quvi_linear_probe_example")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LinearProbeTemplate {

    /** 표의 source 칸 — 배포의 Probe Template은 모두 agent 로 들어온다. */
    public static final String SOURCE = "QUVIBOT";

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_linear_probe_example")
    @SequenceGenerator(name = "seq_quvi_linear_probe_example", sequenceName = "seq_quvi_linear_probe_example",
            allocationSize = 1)
    private Long id;

    @Column(name = "source", nullable = false, length = 20)
    private String source;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TrainingExampleStatus status;

    /** 종류를 {@code GuardrailRule.JUDGE_KINDS} 순서로 쉼표로 이은 것, 아무것도 담지 않으면 {@code NONE}. */
    @Column(name = "answer", length = 100)
    private String answer;

    @Column(name = "memo", length = 1000)
    private String memo;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
