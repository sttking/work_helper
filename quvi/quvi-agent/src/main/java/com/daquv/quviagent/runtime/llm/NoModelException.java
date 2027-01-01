package com.daquv.quviagent.runtime.llm;

/**
 * 이 사람에게 쓸 모델이 하나도 없다 — 배포가 등록한 것이 없거나({@link #notRegistered()}) Group 이 모두 닫았다. 턴은 이것을 답 한 줄로
 * 끝낸다({@link NoModelSentence}).
 */
public final class NoModelException extends RuntimeException {

    private final boolean notRegistered;

    public NoModelException(String message, boolean notRegistered) {
        super(message);
        this.notRegistered = notRegistered;
    }

    public boolean notRegistered() {
        return notRegistered;
    }

    /** 원인 사슬 안의 이 예외 — 없으면 null. */
    public static NoModelException in(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof NoModelException e) {
                return e;
            }
        }
        return null;
    }
}
