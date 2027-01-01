package com.daquv.quviagent.llm.common;

/**
 * LLM 응답이 비어있거나 choices/candidates가 없을 때 발생하는 예외.
 */
public class LlmEmptyResponseException extends LlmException {

    public LlmEmptyResponseException(String message, String provider) {
        super(message, provider);
    }
}
