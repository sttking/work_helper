package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "quvi_generation")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Generation {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "node_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Node node;

    @Column(name = "model")
    private String model;

    @Column(name = "generation_start")
    private LocalDateTime generationStart;

    @Column(name = "generation_end")
    private LocalDateTime generationEnd;

    @Column(name = "token_usage", length = 4000)
    private String tokenUsage;

    // 이 호출에 실은 tool choice — 입력의 나머지 필드(system prompt·messages·tool 정의·응답 형식)는 본문이라 text_store 에
    // 산다. null = 싣지 않았거나 입력을 남기지 않는 호출이다. 폭은 byte 다.
    public static final int TOOL_CHOICE_MAX_BYTES = 255;

    @Column(name = "tool_choice", length = TOOL_CHOICE_MAX_BYTES)
    private String toolChoice;

    // 실패한 호출이 무엇으로 끝났는지 — turn 의 실패 분류(WorkflowFailure)와 같은 이름이다. null = 성공했거나, 분류가 없는
    // 실패이거나, 이 기록 전의 호출이다. 폭은 byte 다.
    public static final int FAILURE_CATEGORY_MAX_BYTES = 64;

    @Column(name = "failure_category", length = FAILURE_CATEGORY_MAX_BYTES)
    private String failureCategory;
}
