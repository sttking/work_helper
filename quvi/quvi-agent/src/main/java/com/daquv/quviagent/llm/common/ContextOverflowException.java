package com.daquv.quviagent.llm.common;

import java.util.List;
import java.util.Locale;

/**
 * LLM 호출 시 input tokens + max_tokens > context window 인 경우 발생하는 예외.
 * 이 예외를 받은 Agent는 context를 압축한 뒤 재시도할 수 있습니다.
 */
public class ContextOverflowException extends LlmException {

    // 기존 생성자 (하위 호환)
    public ContextOverflowException(String message) {
        super(message, "unknown");
    }

    public ContextOverflowException(String message, Throwable cause) {
        super(message, "unknown", cause);
    }

    // provider 포함 생성자
    public ContextOverflowException(String message, String provider) {
        super(message, provider);
    }

    public ContextOverflowException(String message, String provider, Throwable cause) {
        super(message, provider, cause);
    }

    /** cause chain <b>전체</b>를 훑는다 — 래핑돼도 잡힌다. */
    public static boolean isCausedBy(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof ContextOverflowException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * 아직 {@link ContextOverflowException} 으로 변환되지 않은 예외가 "컨텍스트 초과" 를 뜻하는지 판정한다.
     * HTTP 경로는 {@link LlmHttpClient} 가, SDK 경로는 각 provider delegate 가 이 판정을 공유한다
     * (같은 로직이 갈라져 한쪽만 고쳐지는 것을 막는다).
     *
     * <p>두 가지 신호를 본다:</p>
     * <ul>
     *   <li><b>HTTP 413</b> — 요청 본문이 상한을 넘어 <b>모델에 닿기 전</b> 프록시/게이트웨이에서 잘린 경우.
     *       본문이 provider 형식이 아니라 nginx 의 HTML 이므로 메시지 매칭으로는 절대 잡히지 않는다.
     *       원인은 결국 "보낸 컨텍스트가 너무 크다" 라서 압축 후 재시도가 정확히 맞는 처방이다.</li>
     *   <li><b>provider 메시지</b> — {@code OVERFLOW_PHRASES}. status code 는 provider 마다 제각각이라
     *       (Gemini 는 400) 문구로만 갈린다.</li>
     * </ul>
     *
     * <p>⚠️ <b>호출 자리는 {@code catch (LlmException)} 이다</b> — 413 을 나르는 {@code LlmHttpException}
     * 이 {@code LlmException} 의 하위라, 더 넓은 {@code catch (Exception)} 에서만 검사하면 그 분기에
     * 영원히 도달하지 않는다.</p>
     */
    public static boolean indicatesOverflow(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof LlmHttpException httpEx
                    && httpEx.getStatusCode() == HTTP_PAYLOAD_TOO_LARGE) {
                return true;
            }
            if (messageIndicatesOverflow(current.getMessage())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean messageIndicatesOverflow(String message) {
        if (message == null) {
            return false;
        }
        String msg = message.toLowerCase(Locale.ROOT);
        if (msg.contains("too large")
                && (msg.contains("max_tokens") || msg.contains("max_completion_tokens"))) {
            return true;
        }
        for (String phrase : OVERFLOW_PHRASES) {
            if (msg.contains(phrase)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 컨텍스트 초과를 뜻하는 provider 문구(소문자 비교).
     *
     * <p>오탐이 미탐보다 비싸다(무의미한 압축 후 재시도) — 각 항목은 "보낸 컨텍스트가 크다" 외의
     * 뜻으로는 등장하지 않는 문장이어야 한다. 반대로 provider 를 하나 빠뜨리면 그 provider 만
     * 조용히 복구 경로 밖으로 새므로, 새 provider 를 붙일 때 그 provider 의 초과 문구를 여기 추가한다.</p>
     */
    private static final List<String> OVERFLOW_PHRASES = List.of(
            "exceeds the maximum number of tokens",  // Gemini/Vertex — 400 INVALID_ARGUMENT 로 온다
            "maximum context length",                // OpenAI Chat Completions 계열(vLLM·OpenRouter)
            "exceeds the context window",            // OpenAI Responses API
            "context_length_exceeded",               // OpenAI error code — 문구가 바뀌어도 code 로 잡힌다
            "prompt is too long"                     // Anthropic
    );

    private static final int HTTP_PAYLOAD_TOO_LARGE = 413;
}
