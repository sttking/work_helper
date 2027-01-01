package com.daquv.quviagent.llm.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.config.LlmConfig;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmRequest {

    /** system prompt (nullable) */
    private String systemPrompt;

    /** 대화 이력 (user/assistant/tool messages) */
    @Builder.Default
    private List<LlmMessage> messages = new ArrayList<>();

    /** native tool 정의 목록 (nullable) */
    private List<ToolDefinition> tools;

    /**
     * tool 호출 강제 모드. provider-agnostic 표현 — 각 RequestBuilder 가 자기 wire format 으로 변환.
     * null = provider 기본값 (보통 auto). 자세한 매핑은 {@link ToolChoice} 참조.
     */
    private ToolChoice toolChoice;

    /**
     * 한 턴에 여러 tool 을 동시에 부를 수 있는지 여부. null = provider 기본값.
     * <p>
     * {@code false} 로 박으면 모델이 한 번에 하나의 tool 만 호출하도록 강제 — tool 결과 의존성이 큰
     * Workflow(앞 tool 결과를 보고 다음 tool 인자를 정해야 하는 경우)에서 합성 오류 방지.
     * <p>
     * provider 별 동작:
     * <ul>
     *     <li>GPT(Responses) / vLLM / OpenRouter: {@code parallel_tool_calls} (OpenAI 표준) 로 전달</li>
     *     <li>Claude: {@code disable_parallel_tool_use} (반대 의미) 로 변환 후 전달</li>
     *     <li>Gemini: native 대응 없음 — 무시</li>
     * </ul>
     */
    private Boolean parallelToolCalls;

    /** structured output (response_format) 설정 (nullable) */
    private ResponseFormatDto responseFormat;

    /**
     * 같은 대화의 요청을 provider 의 같은 cache 로 보내는 라우팅 키 — 밖으로 나가는 값이라 식별자를 그대로 싣지 않는다
     * ({@code LlmCacheKey}). null 이면 싣지 않는다.
     */
    private String cacheKey;

    /** null 이면 도구를 싣는 요청은 {@link CarriedPrefix#WHOLE}(도구 루프), 아니면 {@link CarriedPrefix#NONE} 으로 본다. */
    private CarriedPrefix carriedPrefix;

    /**
     * vLLM body 의 {@code vllm_xargs} — 서버에 띄운 logits processor 가 읽는 요청별 값. vLLM 이 아닌 provider 는 싣지 않는다.
     * 값은 문자열·숫자·그 목록만 된다(vLLM 이 중첩 객체를 400 으로 거절한다). null 이면 싣지 않는다.
     */
    private Map<String, Object> vllmXargs;

    /**
     * 토큰 스트리밍 사용 여부.
     * true 면 provider의 SSE 엔드포인트를 사용하고 {@code callLLMStream(...)} 과 함께 호출되어야 한다.
     * {@code callLLM(...)} 비스트림 경로에서는 이 값이 무시된다.
     */
    private boolean streaming;

    /** 녹음을 들린 그대로 받아쓴다. false 면 읽기 좋게 다듬는다. 녹음이 없는 요청은 보지 않는다. */
    private boolean verbatim;

    /**
     * 이 요청 한 번의 출력 상한. null = {@link LlmConfig#requestMaxTokens()}.
     * 호출 측이 채우는 값이 아니다 — {@code LlmClient} 가 창에 맞춰 줄일 때 매 호출 다시 쓴다.
     */
    private Integer maxTokens;

    /** provider request builder 가 싣는 출력 상한. null 이면 그 필드를 싣지 않는다 — {@link LlmConfig#requestMaxTokens()}. */
    public Integer effectiveMaxTokens(LlmConfig llmConfig) {
        return maxTokens != null ? maxTokens : llmConfig.requestMaxTokens();
    }

    /**
     * system prompt + 단일 user message로 간단한 요청 생성
     */
    public static LlmRequest of(String systemPrompt, String userMessage) {
        List<LlmMessage> messages = new ArrayList<>();
        messages.add(LlmMessage.user(userMessage));
        return LlmRequest.builder()
                .systemPrompt(systemPrompt)
                .messages(messages)
                .build();
    }

    /**
     * 단일 user message만으로 요청 생성 (system prompt 없음)
     */
    public static LlmRequest ofUser(String userMessage) {
        List<LlmMessage> messages = new ArrayList<>();
        messages.add(LlmMessage.user(userMessage));
        return LlmRequest.builder()
                .messages(messages)
                .build();
    }

    /**
     * tools가 포함된 요청인지 확인
     */
    public boolean hasTools() {
        return tools != null && !tools.isEmpty();
    }

    public CarriedPrefix effectiveCarriedPrefix() {
        if (carriedPrefix != null) {
            return carriedPrefix;
        }
        return hasTools() ? CarriedPrefix.WHOLE : CarriedPrefix.NONE;
    }

    /**
     * responseFormat이 포함된 요청인지 확인
     */
    public boolean hasResponseFormat() {
        return responseFormat != null && responseFormat.getSchema() != null;
    }
}
