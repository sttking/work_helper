package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

import java.util.List;

/**
 * 함수 호출. 이름이 클래스로 승격된 것({@link Count} 등)과 그렇지 않은 것({@link Anonymous})이
 * 갈리는데, 승격 목록이 곧 우리가 <b>의미를 아는</b> 함수 집합이다 — 모르는 함수는 이름만 들고
 * {@code Anonymous} 로 남아 재생성 때 원문대로 나간다.
 */
public abstract class Func extends Condition {

    public List<Expression> arguments() {
        // Anonymous 의 this 는 인자가 아니라 함수 이름 글자다.
        return arg("this") instanceof Expression single ? List.of(single) : list("expressions");
    }
}
