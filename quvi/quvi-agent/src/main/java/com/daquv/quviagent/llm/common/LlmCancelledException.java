package com.daquv.quviagent.llm.common;

/**
 * 사용자/상위 실행기의 <b>취소</b>로 끊긴 LLM 호출.
 *
 * <p>{@link LlmTimeoutException} 과 구분하는 이유는 원인이 다르기 때문이다 — 타임아웃은 상대가
 * 늦은 것(재시도 가치 있음)이고, 이건 우리가 결과를 더 이상 원하지 않는 것이다. 재시도하면
 * 취소가 무효가 되므로 {@link LlmRetryPolicy} 는 이 예외를 다시 하지 않는다.
 *
 * @see LlmAbortScope
 */
public class LlmCancelledException extends LlmException {

    public LlmCancelledException(String message, String provider) {
        super(message, provider);
    }

    public LlmCancelledException(String message, String provider, Throwable cause) {
        super(message, provider, cause);
    }

    /** cause chain 에 취소가 있는지 — 상위 loop 가 "에러"와 "취소"를 갈라 보기 위해 쓴다. */
    public static boolean isCausedBy(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            if (t instanceof LlmCancelledException) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
