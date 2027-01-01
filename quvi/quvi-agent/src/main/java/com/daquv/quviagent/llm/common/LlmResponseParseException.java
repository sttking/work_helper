package com.daquv.quviagent.llm.common;

/**
 * LLM 응답 파싱 실패 시 발생하는 예외.
 */
public class LlmResponseParseException extends LlmException {

    public LlmResponseParseException(String message, String provider) {
        super(message, provider);
    }

    public LlmResponseParseException(String message, String provider, Throwable cause) {
        super(message, provider, cause);
    }
}
