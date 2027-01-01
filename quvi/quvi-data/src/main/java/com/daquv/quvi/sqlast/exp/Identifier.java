package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * 식별자 한 조각. {@code this} 는 <b>인용부호를 벗긴</b> 이름이고 {@code quoted} 가 원문의 인용
 * 여부다.
 *
 * <p><b>함정</b>: {@code quoted} 를 버리고 이름만 남기면 재생성이 대소문자를 접는다 — 인용하지
 * 않은 식별자는 방언이 정한 규칙(postgres 는 소문자, oracle 은 대문자)으로 접히지만 인용한
 * 식별자는 원문 그대로여야 하고, 그 둘을 가르는 정보가 이 불리언 하나뿐이다.
 */
public final class Identifier extends Expression {

    public static Identifier of(String name, boolean quoted) {
        Identifier identifier = new Identifier();
        identifier.set("this", name);
        identifier.set("quoted", quoted);
        return identifier;
    }

    public String name() {
        return string("this");
    }

    public boolean quoted() {
        return flag("quoted");
    }
}
