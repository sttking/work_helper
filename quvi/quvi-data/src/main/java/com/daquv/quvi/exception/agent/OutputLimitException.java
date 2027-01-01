package com.daquv.quvi.exception.agent;

import com.daquv.quvi.i18n.PersonSentence;
import com.daquv.quvi.i18n.UiLanguage;

/**
 * LLM 응답이 출력 한도에서 끊겨 tool 호출도 답도 못 받은 실패(finishReason=LENGTH). 재시도한다.
 *
 * <p>DB 연결 실패와 같은 정해진 사고다 — 고객 데이터를 싣지 않고 무엇을 하면 되는지 말할 수 있어, 화면은 일반 문구 대신 이
 * 사고의 문구를 낸다({@link AgentExceptions#userMessage}·{@link AgentExceptions#operatorMessage}).
 */
public class OutputLimitException extends RetryableAgentException {

    /** 응답의 errorCode 이자 실패 분류 — text_store 에 굳어 남고 호출자가 이 값으로 사고를 가르므로 바꾸지 않는다. */
    public static final String CODE = "LLM_OUTPUT_LIMIT";

    private final boolean toolsOff;

    /** @param toolsOff 마지막 답을 강제해 tool 을 막은 호출(toolChoice=none)이 끊겼나 */
    public OutputLimitException(boolean toolsOff) {
        super(toolsOff
                ? "tool 을 막고(toolChoice=none) 마지막 답을 받던 LLM 응답이 출력 한도에서 끊김 (finishReason=LENGTH)"
                : "LLM 응답이 출력 한도에서 끊김 (finishReason=LENGTH)");
        this.toolsOff = toolsOff;
    }

    public boolean toolsOff() {
        return toolsOff;
    }

    /** cause chain 에 출력 한도 실패가 있으면 그것, 없으면 null. */
    public static OutputLimitException find(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof OutputLimitException e) {
                return e;
            }
        }
        return null;
    }

    /**
     * 사용자 자리에 서는 문구 — language 가 null 이면 한국어.
     *
     * <p>함정: 응답의 {@code errorCode} 는 이 문장을 알아보는 것({@link #codeOfNotice})으로 붙는다 — 문장은
     * {@link PersonSentence#OUTPUT_LIMIT} 에서 두 언어를 함께 고친다.
     */
    public static String notice(UiLanguage language) {
        return PersonSentence.OUTPUT_LIMIT.in(language);
    }

    /** 답이 {@link #notice} 로 쓴 문구면(어느 언어판이든) {@link #CODE}, 아니면 null. */
    public static String codeOfNotice(String answer) {
        return PersonSentence.OUTPUT_LIMIT.isAnyOf(answer) ? CODE : null;
    }
}
