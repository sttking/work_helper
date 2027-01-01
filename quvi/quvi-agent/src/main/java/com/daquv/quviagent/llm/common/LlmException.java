package com.daquv.quviagent.llm.common;

/**
 * LLM 모듈(`com.daquv.quviagent.llm`)의 최상위 LLM 예외.
 * 모든 LLM 관련 예외는 이 클래스를 상속하며, RuntimeException 하위이므로
 * 기존 catch(RuntimeException) 코드와 하위 호환됩니다.
 */
public abstract class LlmException extends RuntimeException {

    private final String provider;

    protected LlmException(String message, String provider) {
        super(message);
        this.provider = provider;
    }

    protected LlmException(String message, String provider, Throwable cause) {
        super(message, cause);
        this.provider = provider;
    }

    public String getProvider() {
        return provider;
    }

    /** cause chain <b>전체</b>를 훑는다 — 직접 cause 만 보는 것이 아니다(래핑돼도 잡힌다). */
    public static boolean isCausedByLlmException(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof LlmException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
