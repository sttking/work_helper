package com.daquv.quviagent.llm.common;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * 모델 목록 조회가 알려준 설정 모델의 {@code owned_by} — 담는 때와 key 는 {@link ModelRoots} 와 같다.
 * {@code modelType} 은 wire 를 고르는 이름이라 그 뒤의 서버를 말하지 않는다 — 서버를 가려야 하는 쪽이 이것을 읽는다.
 */
public final class ModelOwners {

    // static 인 이유: ModelRoots 와 같다 — 읽는 쪽(토큰 근사)은 bean 이 아니고, 조회는 다른 경로가 한다
    private static final Map<String, String> OWNERS = new ConcurrentHashMap<>();

    private ModelOwners() {
    }

    public static void record(LlmConfig config, Optional<String> owner) {
        owner.ifPresent(o -> OWNERS.put(config.modelKey(), o));
    }

    public static Optional<String> lookup(LlmConfig config) {
        return Optional.ofNullable(OWNERS.get(config.modelKey()));
    }
}
