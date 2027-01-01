package com.daquv.quviagent.llmsetting;

import java.time.LocalDateTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 공급자에 등록한 모델 하나 — 요청에 나가는 이름과 사람이 고르는 이름. */
@Entity
@Table(name = "quring_llm_model")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class LlmModel {

    @Id
    @Column(name = "model_id", length = 36, nullable = false)
    private String modelId;

    @Column(name = "provider_id", length = 36, nullable = false)
    private String providerId;

    @Column(name = "model_nm", length = 200, nullable = false)
    private String modelName;

    @Column(name = "display_nm", length = 200, nullable = false)
    private String displayName;

    /** null = 제품 기본값. */
    @Column(name = "max_tokens")
    private Integer maxTokens;

    /** null = 공급자에게 묻는다. */
    @Column(name = "context_window_tokens")
    private Integer contextWindowTokens;

    @Column(name = "temperature")
    private Double temperature;

    @Column(name = "top_p")
    private Double topP;

    @Column(name = "top_k")
    private Integer topK;

    @Column(name = "thinking_budget")
    private Integer thinkingBudget;

    @Column(name = "verbosity", length = 20)
    private String verbosity;

    @Column(name = "effort", length = 20)
    private String effort;

    // 1·0, 비면 null — BOOLEAN 은 DBMS 마다 다른 형이 된다. null 은 "기본(켬)" 이라 0 과 다르다.
    @Column(name = "streaming")
    private Integer streaming;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    LlmModel(String modelId, String providerId, String modelName, String displayName, Integer maxTokens,
             Integer contextWindowTokens, ModelCallSettings callSettings, String createdBy, LocalDateTime createdAt) {
        this.modelId = modelId;
        this.providerId = providerId;
        this.modelName = modelName;
        this.displayName = displayName;
        this.maxTokens = maxTokens;
        this.contextWindowTokens = contextWindowTokens;
        applyCallSettings(callSettings);
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.updatedBy = createdBy;
        this.updatedAt = createdAt;
    }

    ModelCallSettings callSettings() {
        return new ModelCallSettings(temperature, topP, topK, thinkingBudget, verbosity, effort,
                streaming == null ? null : streaming >= 1);
    }

    void change(String name, String display, Integer maxTokens, Integer contextWindowTokens,
                ModelCallSettings callSettings, String by, LocalDateTime at) {
        this.modelName = name;
        this.displayName = display;
        this.maxTokens = maxTokens;
        this.contextWindowTokens = contextWindowTokens;
        applyCallSettings(callSettings);
        this.updatedBy = by;
        this.updatedAt = at;
    }

    private void applyCallSettings(ModelCallSettings c) {
        ModelCallSettings s = c == null ? ModelCallSettings.NONE : c;
        this.temperature = s.temperature();
        this.topP = s.topP();
        this.topK = s.topK();
        this.thinkingBudget = s.thinkingBudget();
        this.verbosity = s.verbosity();
        this.effort = s.effort();
        this.streaming = s.streaming() == null ? null : (s.streaming() ? 1 : 0);
    }
}
