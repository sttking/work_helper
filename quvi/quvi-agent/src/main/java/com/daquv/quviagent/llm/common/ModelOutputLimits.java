package com.daquv.quviagent.llm.common;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * 모델 목록 조회가 알려준 출력 토큰 상한 — key 는 {@link ProviderWindowCache} 와 같다. 조회는 하지 않고, context window 를
 * 조회하거나 연결 테스트가 목록을 받을 때 담는다. 저장 검증이 읽으므로 그 전에 조회가 없었던 모델은 비어 있다(그때는 견주지 않는다).
 */
public final class ModelOutputLimits {

    // static 인 이유: 조회는 요청 경로·연결 테스트가 하고 읽는 쪽은 설정 저장이라 서로 bean 을 공유하지 않는다
    private static final Map<String, Integer> LIMITS = new ConcurrentHashMap<>();

    private ModelOutputLimits() {
    }

    public static void record(LlmConfig config, Optional<Integer> limit) {
        limit.ifPresent(l -> LIMITS.put(config.modelKey(), l));
    }

    public static Optional<Integer> lookup(LlmConfig config) {
        return Optional.ofNullable(LIMITS.get(config.modelKey()));
    }
}
