package com.daquv.quviagent.llmsetting;

/**
 * 등록한 모델 하나와 그 공급자. 같으면 같은 client 를 쓴다 — 공급자의 주소·자격 하나라도 바뀌면 다르다.
 *
 * @param name      사람이 고르는 이름
 * @param modelName 요청의 model 칸에 나가는 이름
 * @param maxTokens null = 제품 기본값
 */
public record RegisteredModel(String id, String name, String modelName, Integer maxTokens, Integer contextWindowTokens,
                              RegisteredProvider provider, ModelCallSettings callSettings) {

    public RegisteredModel(String id, String name, String modelName, Integer maxTokens, Integer contextWindowTokens,
                           RegisteredProvider provider) {
        this(id, name, modelName, maxTokens, contextWindowTokens, provider, ModelCallSettings.NONE);
    }
}
