package com.daquv.quviagent.llm.common;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * 모델 목록 조회가 알려준 원 모델 경로 — key 는 {@link ProviderWindowCache} 와 같다. 조회는 하지 않고, context window 를
 * 조회하거나 연결 테스트가 목록을 받을 때 담는다. 요청 본문을 짓는 쪽은 담긴 값만 읽으므로 첫 조회 전에는 비어 있다.
 */
public final class ModelRoots {

    // static 인 이유: 요청 빌더는 bean 이 아니라 provider client 마다 만들어지는데, 조회는 다른 경로가 한다
    private static final Map<String, String> ROOTS = new ConcurrentHashMap<>();

    private ModelRoots() {
    }

    public static void record(LlmConfig config, Optional<String> root) {
        root.ifPresent(r -> ROOTS.put(config.modelKey(), r));
    }

    public static Optional<String> lookup(LlmConfig config) {
        return Optional.ofNullable(ROOTS.get(config.modelKey()));
    }
}
