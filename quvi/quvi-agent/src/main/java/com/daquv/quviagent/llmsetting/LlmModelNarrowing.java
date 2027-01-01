package com.daquv.quviagent.llmsetting;

import java.util.Optional;
import java.util.Set;

/**
 * 한 사람의 Group 들이 쓸 수 있는 모델을 좁힌 것(PID-I31) — 배포가 등록한 것 위에서 좁히기만 한다. 세는 Group 은 그 자리에 적용되는
 * Group 이다: 대화 안이면 대화의 Universe 에 닿는 것과 어느 Universe 에도 닿지 않는 것, 대화 밖이면 그 사람의 기본 Universe 를 대화의
 * Universe 로 본 것.
 *
 * <p>계약: LLM 호출마다 불린다 — 구현은 DB 를 매번 읽지 않는다.
 *
 * @see #allowedModelIds(String, Long)
 */
public interface LlmModelNarrowing {

    LlmModelNarrowing NONE = new LlmModelNarrowing() {
        @Override
        public Optional<Set<String>> allowedModelIds(String userId) {
            return Optional.empty();
        }

        @Override
        public Optional<Set<String>> allowedModelIds(String userId, Long universeId) {
            return Optional.empty();
        }
    };

    /**
     * 대화 밖 — 계정의 기본 모델을 고르는 화면, 사람을 가리는 대화 밖의 호출.
     *
     * @return 비었으면 어느 Group 도 모델 목록을 두지 않았다(좁히지 않는다). 있으면 목록을 둔 Group 모두가 허락한 모델 id
     */
    Optional<Set<String>> allowedModelIds(String userId);

    /**
     * 대화 안 — 그 대화의 Universe 에 적용되는 Group 이 허락한 것.
     *
     * @param universeId 대화가 선 Universe. null 이면 어느 Universe 에도 서지 않은 대화다
     */
    Optional<Set<String>> allowedModelIds(String userId, Long universeId);
}
