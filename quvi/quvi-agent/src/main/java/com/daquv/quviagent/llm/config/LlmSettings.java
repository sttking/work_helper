package com.daquv.quviagent.llm.config;

import lombok.Builder;
import lombok.Getter;

/**
 * agent 가 {@link LlmConfigFactory} 에 주는 LLM 설정 — quvi-data 의 {@code Setting}(LLM 칸)과 {@code QuviSettingDefaults} 를 대신한다.
 * agent 에는 설정 화면도 DB 의 Setting 도 없어 등록한 공급자와 모델에서 온다 — 자격은 여기 없고 {@link LlmConfigFactory} 에 따로 준다. 이름이 quvi-data 의 getter 와 같은 것은
 * {@link LlmConfigFactory} 가 quvi-data 의 것과 줄 단위로 견주어지게 하려는 것이다.
 */
@Getter
@Builder
public class LlmSettings {

    public static final double LLM_TEMPERATURE = 0.1;
    /**
     * 출력 상한({@code llmMaxTokens})을 비워 둔 모델에 요청이 싣는 값은 없다 — 모델 서버의 기본값이 선다. 예외는 요청에 그 필드가
     * 필수인 Claude 하나로, 이 값을 채워 보낸다: 지금 Claude 모델이 낼 수 있는 출력 상한(32k~64k) 안이라 모델이 거절하지 않고, 창이
     * 작으면 {@code ModelTokenCalibration#capOutput} 이 이번 요청만 줄인다.
     */
    public static final int CLAUDE_REQUIRED_MAX_TOKENS = 32_768;
    /** 출력 상한을 비운 모델에서 입력 천장(압축 임계)을 셀 때 출력 몫으로 떼어 두는 토큰 — 요청에 싣지는 않는다. */
    public static final int OUTPUT_RESERVE_TOKENS = 32_768;
    public static final int LLM_THINKING_BUDGET = 0;
    public static final String LLM_VERBOSITY = "";
    public static final String LLM_EFFORT = "";
    public static final boolean LLM_STREAMING = true;
    public static final boolean LLM_PARALLEL_TOOL_CALLS = false;

    private final String llmModelType;
    private final String llmUrl;
    private final String llmModelName;
    private final Double llmTemperature;
    private final Integer llmMaxTokens;
    private final Double llmTopP;
    private final Integer llmTopK;
    private final Integer llmThinkingBudget;
    private final String llmVerbosity;
    private final String llmEffort;
    private final Boolean llmStreaming;
    private final Boolean llmParallelToolCalls;
    private final Integer llmContextWindowTokens;
}
