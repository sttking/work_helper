package com.daquv.quviagent.llm.dto;

import java.util.HashMap;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolCall {

    /** 이 key 가 든 arguments 는 읽지 못한 인자다 — node 가 tool 을 실행하지 않고 ARGS_PARSE_ERROR 로 돌려준다. */
    public static final String PARSE_ERROR_KEY = "_parseError";
    public static final String RAW_ARGS_KEY = "_rawArgs";
    private static final int RAW_ARGS_MAX_CHARS = 3000;

    /** tool call ID (multi-turn에서 매칭용) */
    private String id;

    /** tool 이름 */
    private String name;

    /** tool arguments */
    private Map<String, Object> arguments;

    /**
     * OpenAI 호환 응답의 {@code tool_calls[].extra_content} 원본 passthrough.
     *
     * <p>Gemini 를 OpenAI 포맷으로 내보내는 곳(게이트웨이(LLMOps)·Vertex AI openapi endpoint)이 thought
     * signature 를 {@code {"google":{"thought_signature":"..."}}} 형태로 이 자리에 실어 보낸다. Vertex AI 는
     * 다음 턴 요청의 functionCall 파트에 이 값이 없으면 400 을 반환하므로, 파싱 측이 받은 것을
     * 그대로 보관했다가 요청 조립 시 되돌려준다.
     *
     * <p><b>받은 것만 되돌려준다</b> — 응답에 없었으면 null 이고, 요청 바디에도 키가 실리지 않는다.
     * 따라서 이 필드를 모르는 provider(OpenAI 본가, vLLM 등)의 wire 포맷은 바뀌지 않는다.
     */
    private Map<String, Object> extraContent;

    /** {@code rawArgs} 는 null 허용 — 원문이 없으면 표지만 단다. */
    public static Map<String, Object> unparsedArguments(Object rawArgs) {
        Map<String, Object> args = new HashMap<>();
        args.put(PARSE_ERROR_KEY, "Function call arguments could not be parsed");
        if (rawArgs != null) {
            String raw = String.valueOf(rawArgs);
            if (raw.length() > RAW_ARGS_MAX_CHARS) {
                raw = raw.substring(0, RAW_ARGS_MAX_CHARS) + "...(truncated)";
            }
            args.put(RAW_ARGS_KEY, raw);
        }
        return args;
    }
}
