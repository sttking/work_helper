package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;

import lombok.*;

import com.daquv.quvi.entity.converter.NodeTypeConverter;

/**
 * Decision Head 하나 — 한 Decision Node 의 판정을 forward 한 번으로 내도록 학습한 가중치. (prompt hash, 모델 이름·주소)에
 * 묶여, 하나라도 지금 node 와 다르면 켜져 있어도 쓰이지 않는다. 가중치는 학습한 Training Run 의 {@link DecisionHeadParam} 행이다.
 */
@Entity
@Table(name = "quvi_decision_head")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DecisionHead {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_decision_head")
    @SequenceGenerator(name = "seq_quvi_decision_head", sequenceName = "seq_quvi_decision_head", allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "node_type", nullable = false, length = 50)
    @Convert(converter = NodeTypeConverter.class)
    private NodeType nodeType;

    @Column(name = "training_run_id", nullable = false)
    private Long trainingRunId;

    @Column(name = "prompt_hash", nullable = false, length = 64)
    private String promptHash;

    @Column(name = "model_name", nullable = false)
    private String modelName;

    @Column(name = "model_endpoint", length = 1000)
    private String modelEndpoint;

    /** 답 자리의 이름표 token, 선택지 순서대로 쉼표로 잇는다. */
    @Column(name = "choice_labels", nullable = false)
    private String choiceLabels;

    @Column(name = "accuracy")
    private Double accuracy;

    /** 학습한 Version 의 Semantic Layer 지문. 없으면 비교하지 못한다 — 지문을 남기지 않던 때의 head 이거나 지문을 쓰지 않는 node 다. */
    @Column(name = "semantic_fingerprint", length = 64)
    private String semanticFingerprint;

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

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
