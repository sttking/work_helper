package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** LLM 호출 한 번 — 그 호출의 Node(회차면 llmCall) 아래에 있다. 응답 글은 text store 에 있다. */
@Entity
@Table(name = "quring_generation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringGeneration {

    @Id
    @Column(name = "generation_id", length = 36, nullable = false)
    private String generationId;

    @Column(name = "node_id", length = 36, nullable = false)
    private String nodeId;

    @Column(name = "model", length = 255)
    private String model;

    @Column(name = "generation_start", nullable = false)
    private LocalDateTime generationStart;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    @Column(name = "total_tokens")
    private Integer totalTokens;

    @Column(name = "failure_category", length = 64)
    private String failureCategory;

    QuringGeneration(String generationId, String nodeId, String model, LocalDateTime generationStart,
                       Integer inputTokens, Integer outputTokens, Integer totalTokens, String failureCategory) {
        this.generationId = generationId;
        this.nodeId = nodeId;
        this.model = model;
        this.generationStart = generationStart;
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
        this.totalTokens = totalTokens;
        this.failureCategory = failureCategory;
    }
}
