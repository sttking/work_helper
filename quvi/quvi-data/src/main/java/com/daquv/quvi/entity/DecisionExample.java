package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;

import lombok.*;

import com.daquv.quvi.entity.converter.NodeTypeConverter;

/**
 * Training Example 하나 — 한 Decision Node 의 판정 입력 하나와 사람이 고른 정답. 판정 입력은 고객 데이터라 행이 아니라
 * text_store({@link TextStoreEntityType#DECISION_EXAMPLE}, entityId = id, field "input")에 봉인해 둔다.
 */
@Entity
@Table(name = "quvi_decision_example")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DecisionExample {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_decision_example")
    @SequenceGenerator(name = "seq_quvi_decision_example", sequenceName = "seq_quvi_decision_example",
            allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "node_type", nullable = false, length = 50)
    @Convert(converter = NodeTypeConverter.class)
    private NodeType nodeType;

    /** 판정 대상의 이름 — LABEL_REVIEW 에서는 결과 column 이름. 같은 turn 을 두 번 가져오지 않는 데 쓴다. */
    @Column(name = "item_name", nullable = false)
    private String itemName;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20)
    private DecisionExampleSource source;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TrainingExampleStatus status;

    /** 사람이 고른 선택지의 뜻. null 이면 아직 고르지 않았고, 학습에 들지 않는다. */
    @Column(name = "answer", length = 30)
    private String answer;

    /** 가져올 때 그 turn 의 판정 — 참고일 뿐 정답이 아니다. */
    @Column(name = "reference_answer", length = 30)
    private String referenceAnswer;

    /**
     * 그 판정을 낸 길 — HEAD 면 운영 중 head 의 판정이고, GENERATION 이면 생성 판정이다. 둘을 섞으면 생성 정확도에 head 가, head 의
     * 운영 정확도에 생성이 끼므로 따로 센다.
     */
    @Column(name = "reference_backend", length = 20)
    private String referenceBackend;

    @Column(name = "memo", length = 1000)
    private String memo;

    @Column(name = "source_workflow_id")
    private String sourceWorkflowId;

    // 운영 중 head 가 이 대상에 고른 것 — head 가 채점한 turn 에서 온 예제에만 있다. 정답이 아니라 운영 정확도를 잴 재료다.
    @Column(name = "served_head_id")
    private Long servedHeadId;

    @Column(name = "served_pick", length = 30)
    private String servedPick;

    @Column(name = "served_at")
    private LocalDateTime servedAt;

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
