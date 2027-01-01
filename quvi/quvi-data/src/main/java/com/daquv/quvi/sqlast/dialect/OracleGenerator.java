package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Generator;
import com.daquv.quvi.sqlast.exp.DateStrToDate;

/**
 * Oracle 이 제 방언 node 를 되돌리는 자리. <b>방언을 늘리는 형태가 이것이다</b> — 기반 생성기에
 * 방언 분기를 넣지 않고 하위 클래스가 제 node 만 받는다. 넣기 시작하면 기반 생성기가 방언
 * 플래그의 목록이 되고, 방언 하나를 늘릴 때마다 나머지 전부가 다시 위험해진다.
 */
final class OracleGenerator extends Generator {

    OracleGenerator(Dialect dialect) {
        super(dialect);
    }

    @Override
    protected String sql(Expression node) {
        if (node instanceof DateStrToDate converted) {
            return "DATE " + super.sql(converted.node("this"));
        }
        return super.sql(node);
    }
}
