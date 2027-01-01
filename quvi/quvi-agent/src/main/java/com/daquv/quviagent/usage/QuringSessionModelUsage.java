package com.daquv.quviagent.usage;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 오케스트레이터가 마지막으로 말한 그 대화의 모델별 합계. */
@Entity
@Table(name = "quring_session_model_usage")
@IdClass(QuringSessionModelUsageId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSessionModelUsage extends InsertedRow<QuringSessionModelUsageId> {

    @Id
    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Id
    @Column(name = "orchestrator", length = 16, nullable = false)
    private String orchestrator;

    @Id
    @Column(name = "model_nm", length = 255, nullable = false)
    private String modelName;

    // 캐시에서 읽은 것을 포함한 총 입력.
    @Column(name = "input_tokens", nullable = false)
    private Long inputTokens;

    @Column(name = "cached_input_tokens", nullable = false)
    private Long cachedInputTokens;

    @Column(name = "output_tokens", nullable = false)
    private Long outputTokens;

    @Override
    public QuringSessionModelUsageId getId() {
        return new QuringSessionModelUsageId(sessionId, orchestrator, modelName);
    }

    QuringSessionModelUsage(String sessionId, String orchestrator, String modelName,
                            long inputTokens, long cachedInputTokens, long outputTokens) {
        this.sessionId = sessionId;
        this.orchestrator = orchestrator;
        this.modelName = modelName;
        this.inputTokens = inputTokens;
        this.cachedInputTokens = cachedInputTokens;
        this.outputTokens = outputTokens;
    }
}
