package com.daquv.quviagent.runtime.llm;

import java.util.function.Supplier;
import com.daquv.quviagent.llm.LlmClient;

/**
 * 대화가 어느 모델로 도는지 — 배포가 등록한 것, 그 사람의 Group 이 좁힌 것, 그 사람·대화가 고른 것을 거쳐 정한다. 호출마다 다시 정해
 * 등록이 바뀌면 재시작 없이 다음 호출부터 따른다.
 */
public interface TurnModels {

    /** 등록부가 없을 때 — 대화가 고른 모델 이름·생각 수준을 배포의 LLM 위에 얹을 뿐이다. */
    TurnModels DEPLOYMENT_ONLY = new TurnModels() {
        @Override
        public Supplier<LlmClient> forConversation(String owner, String model, String effort,
                                                   Supplier<LlmClient> deploymentDefault) {
            return ChosenLlm.over(deploymentDefault, model, effort);
        }

        @Override
        public Supplier<LlmClient> forPerson(String person, Supplier<LlmClient> deploymentDefault) {
            return deploymentDefault;
        }
    };

    /**
     * @param model             대화가 고른 것(등록한 모델의 id). null 이면 그 사람의 기본
     * @param effort            null 이면 모델의 것
     * @param deploymentDefault 배포의 기본 모델 — 고른 것이 그것이면 이 client 를 그대로 쓴다
     */
    Supplier<LlmClient> forConversation(String owner, String model, String effort, Supplier<LlmClient> deploymentDefault);

    /**
     * 그 Universe 에 선 대화 — 그 대화에 적용되는 Group 이 좁힌 것 안에서 고른다.
     *
     * @param universeId 대화가 선 Universe. null 이면 어느 Universe 에도 서지 않은 대화다
     */
    default Supplier<LlmClient> forConversation(String owner, Long universeId, String model, String effort,
                                                Supplier<LlmClient> deploymentDefault) {
        return forConversation(owner, model, effort, deploymentDefault);
    }

    /** 대화 밖에서 그 사람이 지금 고르면 답할 모델 — 계정의 기본, 없으면 배포의 기본. */
    Supplier<LlmClient> forPerson(String person, Supplier<LlmClient> deploymentDefault);
}
