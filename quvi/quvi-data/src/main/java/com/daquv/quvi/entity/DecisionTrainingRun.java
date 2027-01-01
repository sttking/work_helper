package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;

import lombok.*;

import com.daquv.quvi.entity.converter.NodeTypeConverter;

/**
 * Training Run 한 번 — 한 Decision Node 의 Training Set 으로 Decision Head 를 학습하고 떼어 둔 예제로 평가한 실행. 평가 결과는
 * text_store({@link TextStoreEntityType#DECISION_RUN}, entityId = id, field "result"), 학습한 가중치는
 * {@link DecisionHeadParam} 행이다.
 */
@Entity
@Table(name = "quvi_decision_training_run")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DecisionTrainingRun {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_decision_training_run")
    @SequenceGenerator(name = "seq_quvi_decision_training_run", sequenceName = "seq_quvi_decision_training_run",
            allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "node_type", nullable = false, length = 50)
    @Convert(converter = NodeTypeConverter.class)
    private NodeType nodeType;

    /** node 의 prompt 를 읽은 Version — 시작할 때 main 으로 풀어 둔 값까지 실제 id 다. */
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TrainingRunStatus status;

    @Column(name = "example_count", nullable = false)
    private int exampleCount;

    @Column(name = "held_out_count", nullable = false)
    private int heldOutCount;

    @Column(name = "held_out_share", nullable = false)
    private double heldOutShare;

    @Column(name = "prompt_hash", length = 64)
    private String promptHash;

    @Column(name = "model_name")
    private String modelName;

    /** 모델 서버 주소 — 같은 이름의 다른 checkpoint 에 head 가 붙지 않게 이름과 함께 맞춘다. */
    @Column(name = "model_endpoint", length = 1000)
    private String modelEndpoint;

    /**
     * 시작할 때 학습에 쓴 Version 의 Semantic Layer 지문 — head 가 옮겨 적는다. 없으면 지문을 쓰지 않는 node 이거나 지문을 남기지
     * 않던 때의 run 이다.
     */
    @Column(name = "semantic_fingerprint", length = 64)
    private String semanticFingerprint;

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

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
