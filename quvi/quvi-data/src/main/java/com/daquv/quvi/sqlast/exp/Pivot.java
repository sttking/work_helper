package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code PIVOT(SUM(x) FOR y IN ('a', 'b'))} 와 그 역({@code unpivot=true}).
 *
 * <p><b>출력 컬럼이 데이터에서 나온다</b> — {@code IN} 목록의 값 하나가 컬럼 하나가 된다.
 * 그래서 이 자리를 못 읽으면 참조 추출이 없는 컬럼을 만들어 낸다.
 */
public class Pivot extends Expression {
}
