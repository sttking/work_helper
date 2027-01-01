package com.daquv.quvi.sqlast.exp;

/**
 * 리터럴. {@code this} 는 <b>따옴표를 벗긴</b> 값의 텍스트고 {@code is_string} 이 갈래다.
 *
 * <p>숫자도 텍스트로 든다 — {@code 1.10} 과 {@code 1.1} 은 값이 같지만 원문이 다르고, 재생성이
 * 원문을 바꾸면 안 되기 때문이다.
 */
public final class Literal extends Condition {

    public static Literal text(String value) {
        return make(value, true);
    }

    public static Literal number(String value) {
        return make(value, false);
    }

    private static Literal make(String value, boolean isString) {
        Literal literal = new Literal();
        literal.set("this", value);
        literal.set("is_string", isString);
        return literal;
    }

    public String value() {
        return string("this");
    }

    public boolean isString() {
        return flag("is_string");
    }
}
