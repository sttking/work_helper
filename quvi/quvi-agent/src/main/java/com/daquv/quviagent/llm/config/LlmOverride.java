package com.daquv.quviagent.llm.config;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * LLM 호출 파라미터 override 한 벌. 필드 null = 그 항목만 아래 층 값을 쓴다 — 묶음이 아니라
 * <b>항목 단위</b>로 통과한다.
 *
 * <p>같은 모양이 두 자리에 선다: node 가 다는 조정과 사람이 다는 조정. 겹치면 node 쪽이 이긴다 — 사람의 조정은
 * node 가 정하지 않은 항목만 채운다. 단 모델(공급자·주소·이름)은 한 항목이라 node 가 하나라도 정하면 사람의 모델 칸은
 * 하나도 섞지 않는다. {@link #layeredOver} 는 항목 단위라 그 묶음은 {@link NodeLlmConfigFactory} 가 지킨다.
 *
 * <p>JSON wire 는 평면이다. 상속으로 항목을 더해도 직렬화 형태는 그대로다 — 중첩 객체로 바꾸면
 * 이미 저장된 조정이 파싱되지 않는다.
 */
@Getter
@Setter
@NoArgsConstructor
public class LlmOverride {

    private String modelName;
    private String modelType;  // vllm, gemini, gpt, claude, openrouter
    private String url;
    private Double temperature;
    private Integer maxTokens;
    private Double topP;
    private Integer topK;
    private Integer thinkingBudget;
    private String verbosity;
    private String effort;
    private Boolean parallelToolCalls;

    /**
     * 이 조정을 {@code under} 위에 항목 단위로 얹은 새 묶음 — 겹치는 항목은 이쪽이 이기고,
     * 비운 항목은 아래 것이 그대로 올라온다.
     *
     * <p>함정: LLM 항목만 옮긴다. node 조정에 함께 실린 실행 제어값은 결과에 없다 — 그쪽은
     * 이 병합과 다른 자리에서 읽힌다.
     */
    public LlmOverride layeredOver(LlmOverride under) {
        if (under == null) {
            return this;
        }
        LlmOverride merged = new LlmOverride();
        layerInto(merged, under);
        return merged;
    }

    /**
     * {@link #layeredOver} 의 병합을 {@code target} 의 LLM 항목에 써 넣는다. {@code under} 는 null 이어도 된다(이쪽 값만 옮긴다).
     */
    // LLM 항목을 더하면 여기와 hasAnyOverride 만 고친다 — 하위 class 가 항목을 손으로 옮기면 새 항목이 컴파일 오류 없이 빠진다.
    protected void layerInto(LlmOverride target, LlmOverride under) {
        LlmOverride below = under != null ? under : new LlmOverride();
        target.modelName = modelName != null ? modelName : below.modelName;
        target.modelType = modelType != null ? modelType : below.modelType;
        target.url = url != null ? url : below.url;
        target.temperature = temperature != null ? temperature : below.temperature;
        target.maxTokens = maxTokens != null ? maxTokens : below.maxTokens;
        target.topP = topP != null ? topP : below.topP;
        target.topK = topK != null ? topK : below.topK;
        target.thinkingBudget = thinkingBudget != null ? thinkingBudget : below.thinkingBudget;
        target.verbosity = verbosity != null ? verbosity : below.verbosity;
        target.effort = effort != null ? effort : below.effort;
        target.parallelToolCalls = parallelToolCalls != null ? parallelToolCalls : below.parallelToolCalls;
    }

    public boolean hasAnyOverride() {
        return modelName != null
                || modelType != null
                || url != null
                || temperature != null
                || maxTokens != null
                || topP != null
                || topK != null
                || thinkingBudget != null
                || verbosity != null
                || effort != null
                || parallelToolCalls != null;
    }
}
