package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

import java.util.ArrayList;
import java.util.List;

/** 테이블 참조. 한정자 분해는 {@link Column} 과 같은 규약이다. */
public final class Table extends Expression {

    /**
     * 이름을 든 자식. <b>테이블 함수</b>({@code FROM db.foo()})면 {@code null} 이다 — 그 자리엔
     * 이름이 아니라 호출이 들어 있다. 캐스트로 단정하면 이름을 묻는 소비자가 거기서 터진다.
     */
    public Identifier identifier() {
        return node("this") instanceof Identifier identifier ? identifier : null;
    }

    /** 테이블 함수면 함수 이름 — 소스의 정체를 묻는 쪽에는 그것이 이름 노릇을 한다. */
    public String name() {
        Identifier identifier = identifier();
        if (identifier != null) {
            return identifier.name();
        }
        Expression function = node("this");
        return function instanceof Anonymous anonymous ? anonymous.string("this")
                : function == null ? null : function.kind();
    }

    /** 한정자로 쓰이는 이름 — 별칭이 있으면 별칭, 없으면 테이블 이름. */
    public String aliasOrName() {
        String alias = aliasName();
        return alias != null ? alias : name();
    }

    /** 별칭이 없으면 {@code null} — 그 경우 이름 자체가 한정자가 된다. */
    public String aliasName() {
        TableAlias alias = (TableAlias) node("alias");
        if (alias == null) {
            return null;
        }
        return alias.node("this") instanceof Identifier identifier ? identifier.name() : null;
    }

    /**
     * 이름과 원문 토큰 하나를 나눠 쓰는 한정자, 왼쪽부터 — bigquery {@code `p.d.t`} 를 가른 {@code p}·{@code d}. 이름의
     * span 이 그 토큰 전체라 <b>이름 자리를 갈아 끼우는 쪽은 이 한정자까지 다시 써야 한다</b>. 이름만 쓰면 한정자가 원문에서
     * 사라진다. 비어 있으면 이름 자리는 이름 하나다.
     */
    public List<Identifier> qualifiersInNameToken() {
        List<Identifier> shared = new ArrayList<>();
        Identifier name = identifier();
        if (name == null || !name.hasSpan()) {
            return shared;
        }
        for (String key : List.of("db", "catalog")) {
            if (!(node(key) instanceof Identifier part) || part.hasSpan()) {
                break;
            }
            shared.add(0, part);
        }
        return shared;
    }
}
