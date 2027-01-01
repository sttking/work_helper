package com.daquv.quvi.dto.pipeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * preview 한 번(DP-C4) — {@code definition} 은 친 그대로의 정의(저장 여부와 상관없다), {@code stream} 은 받을 Stream 의 테이블
 * (비우면 첫 Stream). {@code definition.sourceKey} 가 비었고 {@code pipelineId} 가 있으면 그 Pipeline 에 저장된 원천 key 를 쓴다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PipelinePreviewRequest(Long pipelineId, String stream, PipelineSaveRequest definition) {
}
