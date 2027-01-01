package com.daquv.quvi.sqlast;

/**
 * @param text  원문 그대로다 — 대소문자를 접지 않고 인용부호도 벗기지 않는다. 재작성을 텍스트 span
 *              편집으로 내릴 때 원문 복원이 여기서 나온다.
 * @param start 원문에서의 시작 오프셋(포함), {@code end} 는 끝(제외).
 */
public record Token(TokenType type, String text, int line, int col, int start, int end) {

    /** 예약어 비교용. 예약어는 대소문자를 가리지 않는다. */
    public boolean is(TokenType type, String keyword) {
        return this.type == type && text.equalsIgnoreCase(keyword);
    }

    public boolean isKeyword(String keyword) {
        return is(TokenType.KEYWORD, keyword);
    }
}
