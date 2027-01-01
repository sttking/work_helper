package com.daquv.quviagent.runtime.loop;

import com.daquv.quviagent.words.Words;

/**
 * 실패·중단한 턴에서 사람에게 쓰는 문장 — quvi-data 의 같은 이름 enum 에서 옮긴 것이라 두 언어판 모두 quvi-data 와 글자 하나 다르지 않다.
 *
 * <p>함정: 한 언어판만 고치거나 판정({@link #startsAnyOf})을 한 언어로 좁히면 그 언어의 턴에서 신호가 빠진다.
 */
public enum PersonSentence {

    UNEXPECTED_FAILURE("turn.failed"),
    ERROR_ID("turn.errorId"),
    TABLES_WITHOUT_EXPLANATION("turn.tablesOnly"),
    /** quvi-data 에는 없다 — 다시 물어도 할 말이 없다고만 답한 턴의 자리에 선다. */
    NO_ANSWER("turn.unanswered");

    private final String key;

    PersonSentence(String key) {
        this.key = key;
    }

    /** @param language 화면 언어. 모르면(null) 한국어 — quvi-data 의 기본 화면 언어다 */
    public String in(String language) {
        return Words.in(language, key);
    }

    public boolean startsAnyOf(String text) {
        return text != null && Words.every(key).stream().anyMatch(text::startsWith);
    }

    /** 일반 실패 문장과 오류 ID — 진단(사유·도구별 횟수)은 로그에만 간다. 내부를 드러내고 화면 언어로 옮길 수 없다. */
    public static String unexpectedFailure(String referenceId, String language) {
        String sentence = UNEXPECTED_FAILURE.in(language);
        return referenceId == null || referenceId.isBlank() ? sentence
                : sentence + Words.in(language, ERROR_ID.key, "id", referenceId);
    }
}
