package com.daquv.quvi.dto.pipeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 정의가 고른 알림(DP-I19) — {@code universeId} 의 받는 곳 {@code recipient} 에, 실패한 실행마다·{@code afterFailures} 번 이어진
 * 실패에 한 번·신선도 초과에 한 번. 셋 다 고르지 않으면 알림이 없다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PipelineNotification(Long universeId, String recipient, Boolean onFailure, Integer afterFailures,
                                   Boolean onStale) {

    public boolean chosen() {
        return Boolean.TRUE.equals(onFailure) || afterFailures != null && afterFailures > 0
                || Boolean.TRUE.equals(onStale);
    }
}
