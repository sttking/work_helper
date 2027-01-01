package com.daquv.quviagent.runtime.llm;

import com.daquv.quviagent.words.Words;

/**
 * 모델이 없어 끝난 턴이 사람에게 하는 말 — 누가 읽느냐에 따라 길이 다르다. 내부 이름이나 예외 글을 싣지 않는다.
 */
public final class NoModelSentence {

    private NoModelSentence() {
    }

    /**
     * @param systemAdmin 말을 건 사람이 System Admin 인가 — 등록은 그 사람이 설정에서 한다
     * @param language    화면 언어. 모르면(null) 한국어
     */
    public static String of(NoModelException cause, boolean systemAdmin, String language) {
        return Words.in(language, !cause.notRegistered() ? "model.none" : systemAdmin ? "model.registerOne" : "model.askAdmin");
    }
}
