package com.daquv.quvi.dto.pipeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 저장 한 건 — 새것이든 고친 것이든 정의 전체다(DP-I1). {@code sourceKey} 가 null 이면 저장된 키를 그대로 두고, 빈 글이면 지운다.
 * {@code operatorUserId} 를 비우면 저장한 사람이 Operator 다(DP-I22).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PipelineSaveRequest(
        String name,
        PipelineSourceKind sourceKind,
        Long targetDbSourceId,
        String targetSchema,
        String scheduleCron,
        Boolean enabled,
        PipelineDefinition definition,
        String sourceKey,
        Long upstreamPipelineId,
        String operatorUserId,
        PipelineNotification notification,
        Integer freshnessMinutes) {

    public PipelineSaveRequest withSourceKey(String key) {
        return new PipelineSaveRequest(name, sourceKind, targetDbSourceId, targetSchema, scheduleCron, enabled, definition,
                key, upstreamPipelineId, operatorUserId, notification, freshnessMinutes);
    }
}
