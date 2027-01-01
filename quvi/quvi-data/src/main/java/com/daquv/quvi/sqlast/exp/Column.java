package com.daquv.quvi.sqlast.exp;

import java.util.ArrayList;
import java.util.List;

/**
 * 컬럼 참조. 한정자는 안쪽부터 {@code this} · {@code table} · {@code db} · {@code catalog} 로
 * 갈라 든다 — {@code a.b.c} 에서 어느 조각이 무엇인지는 <b>파싱 시점에 정할 수 없고</b>
 * (스키마가 없다) 오른쪽부터 채우는 규약으로 고정한다. 관계 경로를 읽는 방언에서 네 조각을 넘는 앞쪽 이름은
 * {@code outer} 목록에 쓴 순서대로 든다 — 네 자리만 읽으면 긴 경로의 앞이 조용히 잘리므로 경로는 {@link #path()} 로 읽는다.
 */
public final class Column extends Condition {

    /**
     * 이름을 든 자식. {@code t.*} 처럼 <b>주 자식이 별표</b>면 {@code null} 이다 — 그 자리엔
     * 이름이 없다. 캐스트로 단정하면 이름을 묻는 소비자가 그 자리에서 터진다.
     */
    public Identifier identifier() {
        return node("this") instanceof Identifier identifier ? identifier : null;
    }

    public String name() {
        Identifier identifier = identifier();
        return identifier == null ? null : identifier.name();
    }

    /** 한정자가 없으면 {@code null}. */
    public String qualifier() {
        return node("table") instanceof Identifier table ? table.name() : null;
    }

    /** 원문에 쓴 순서의 이름들. {@code t.*} 의 별표는 이름이 아니라 빠진다. */
    public List<Identifier> path() {
        List<Identifier> path = new ArrayList<>(4);
        list("outer").forEach(part -> path.add((Identifier) part));
        for (String key : List.of("catalog", "db", "table", "this")) {
            if (node(key) instanceof Identifier part) {
                path.add(part);
            }
        }
        return path;
    }
}
