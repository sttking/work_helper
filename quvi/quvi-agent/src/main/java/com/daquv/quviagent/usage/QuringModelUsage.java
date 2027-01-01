package com.daquv.quviagent.usage;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 모델 하나가 한 시간(UTC)에 쓴 토큰의 합. */
@Entity
@Table(name = "quring_model_usage")
@IdClass(QuringModelUsageId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringModelUsage extends InsertedRow<QuringModelUsageId> {

    @Id
    @Column(name = "orchestrator", length = 16, nullable = false)
    private String orchestrator;

    @Id
    @Column(name = "model_nm", length = 255, nullable = false)
    private String modelName;

    @Id
    @Column(name = "bucket_start", nullable = false)
    private LocalDateTime bucketStart;

    // 캐시에서 읽은 것을 포함한 총 입력.
    @Column(name = "input_tokens", nullable = false)
    private Long inputTokens;

    @Column(name = "cached_input_tokens", nullable = false)
    private Long cachedInputTokens;

    @Column(name = "output_tokens", nullable = false)
    private Long outputTokens;

    @Override
    public QuringModelUsageId getId() {
        return new QuringModelUsageId(orchestrator, modelName, bucketStart);
    }

    QuringModelUsage(String orchestrator, String modelName, LocalDateTime bucketStart,
                     long inputTokens, long cachedInputTokens, long outputTokens) {
        this.orchestrator = orchestrator;
        this.modelName = modelName;
        this.bucketStart = bucketStart;
        this.inputTokens = inputTokens;
        this.cachedInputTokens = cachedInputTokens;
        this.outputTokens = outputTokens;
    }
}
