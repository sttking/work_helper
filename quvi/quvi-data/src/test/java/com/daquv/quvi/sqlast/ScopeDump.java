package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.exp.Table;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * scope 트리를 정규 문자열로. {@link AstDump} 와 같은 이유로 존재하고 같은 규율을 따른다 —
 * <b>파이썬 짝({@code script/sqlast_port/ast_dump.py} 의 {@code scope_dump})과 한 글자도
 * 달라지면 안 된다.</b>
 *
 * <p><b>컬럼은 싣지 않는다.</b> 상류는 {@code IN (SELECT …)} 안의 컬럼을 바깥 scope 에도 실어
 * 주는데 우리는 그러지 않는다({@link Scope} 클래스doc). 그 편차를 오라클에 넣으면 diff 가
 * 잡아야 할 <b>진짜 어긋남</b>을 상수 잡음이 덮는다. 싣는 것은 이름 해소의 결과 — 어떤 이름이
 * 실테이블이고 어떤 이름이 파생인가 — 뿐이고, 그게 이 클래스가 존재하는 이유다.
 */
public final class ScopeDump {

    private ScopeDump() {
    }

    public static String of(Scope root) {
        StringBuilder out = new StringBuilder();
        for (Scope scope : root.traverse()) {
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append('[').append(scope.expression().kind());

            List<String> names = new ArrayList<>(scope.sources().keySet());
            // 등록 순서는 두 구현이 같을 이유가 없다. 순서는 의미가 아니다.
            Collections.sort(names);
            out.append(" src(");
            Map<String, Object> sources = scope.sources();
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                String name = names.get(i);
                Object source = sources.get(name);
                out.append(name).append('=');
                out.append(source instanceof Table table
                        ? "Table:" + table.name()
                        : "Scope:" + ((Scope) source).expression().kind());
            }
            out.append(") tbl(");
            List<Table> tables = scope.tables();
            for (int i = 0; i < tables.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(tables.get(i).name());
            }
            out.append(")]");
        }
        return out.toString();
    }
}
