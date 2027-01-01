package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;

import lombok.*;

/**
 * Linear Probe 의 Training Run 하나 — Training Set 전부로 모델 하나의 Linear Probe 를 학습하고 교차 검증으로 잰 실행. 가중치는
 * text_store({@link TextStoreEntityType#LINEAR_PROBE_RUN}, entityId = id)에 둔다.
 */
@Entity
@Table(name = "quvi_linear_probe_run")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LinearProbeRun {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_linear_probe_run")
    @SequenceGenerator(name = "seq_quvi_linear_probe_run", sequenceName = "seq_quvi_linear_probe_run",
            allocationSize = 1)
    private Long id;

    @Column(name = "model_name", nullable = false)
    private String modelName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TrainingRunStatus status;

    @Column(name = "example_count", nullable = false)
    private int exampleCount;

    @Column(name = "error", length = 1000)
    private String error;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** 실행하는 thread 가 예제마다 찍는다 — 이것이 오래되면 서버가 다시 떠 끊긴 run 이다. */
    @Column(name = "heartbeat_at")
    private LocalDateTime heartbeatAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    // 교차 검증 평가 JSON — 종류(GuardrailRule.JUDGE_KINDS) 둘 × threshold 넷의 고정 묶음이라 1KB 를 넘지 않는다. null = 끝나지
    // 않았거나 실패한 run.
    public static final int EVALUATION_MAX_BYTES = 2000;

    @Column(name = "evaluation", length = EVALUATION_MAX_BYTES)
    private String evaluation;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
