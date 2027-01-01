package com.daquv.quviagent.llmsetting;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 배포가 등록한 LLM 공급자 한 곳 — 종류와 주소. 자격은 봉인해 긴 글 표에 따로 둔다. */
@Entity
@Table(name = "quring_llm_provider")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class LlmProvider {

    @Id
    @Column(name = "provider_id", length = 36, nullable = false)
    private String providerId;

    @Column(name = "provider_nm", length = 200, nullable = false)
    private String providerName;

    @Column(name = "model_type", length = 30, nullable = false)
    @StoredCodes(value = {},
            unread = "모르는 제공자의 모델은 고를 수 없다")
    private String modelType;

    @Column(name = "endpoint_url", length = 1000)
    private String endpointUrl;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    LlmProvider(String providerId, String providerName, String modelType, String endpointUrl, String createdBy,
                LocalDateTime createdAt) {
        this.providerId = providerId;
        this.providerName = providerName;
        this.modelType = modelType;
        this.endpointUrl = endpointUrl;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.updatedBy = createdBy;
        this.updatedAt = createdAt;
    }

    void change(String name, String type, String url, String by, LocalDateTime at) {
        this.providerName = name;
        this.modelType = type;
        this.endpointUrl = url;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    void touch(String by, LocalDateTime at) {
        this.updatedBy = by;
        this.updatedAt = at;
    }
}
