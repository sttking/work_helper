package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.ColumnEquality;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.SourceColumn;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 이어 붙인 결과 헤더를 조합 컬럼이 등록된 Code Mapping 에 잇는다.
 *
 * <p>조각이 등록된 순서와 하나씩 같아야 잇는다. 테이블이 달라도 같은 값이라는 근거(문장의 ON·WHERE 등식, SL join)가
 * 있으면 같은 조각으로 친다 — 계좌의 부점코드를 부점 테이블의 부점코드 자리에 쓰는 SQL 이 흔하다.
 * 소속을 모르는 조각이 있거나 맞는 mapping 이 둘 이상이면 잇지 않는다 — 코드가 그대로 보이는 것은 사람이 알아채지만,
 * 틀린 이름은 아무도 모른다.
 */
final class CombinedColumnMatcher {

    private final Map<String, String> parent = new HashMap<>();

    CombinedColumnMatcher(List<ColumnEquality> equalities) {
        for (ColumnEquality equality : equalities) {
            union(CombinedColumns.keyOf(equality.left().table(), equality.left().column()),
                    CombinedColumns.keyOf(equality.right().table(), equality.right().column()));
        }
    }

    /** @return 이을 mapping 의 키. 없거나 둘 이상이면 {@code null} */
    String match(List<SourceColumn> parts, List<CodeMappingService.CombinedMapping> mappings) {
        String found = null;
        for (CodeMappingService.CombinedMapping mapping : mappings) {
            if (!sameParts(parts, mapping.parts())) {
                continue;
            }
            if (found != null && !found.equals(mapping.key())) {
                return null;
            }
            found = mapping.key();
        }
        return found;
    }

    private boolean sameParts(List<SourceColumn> parts, List<CombinedColumns.Part> registered) {
        if (parts.size() != registered.size()) {
            return false;
        }
        for (int i = 0; i < parts.size(); i++) {
            SourceColumn part = parts.get(i);
            CombinedColumns.Part expected = registered.get(i);
            if (part.table() == null || part.column() == null) {
                return false;
            }
            if (!expected.sameAs(part.table(), part.column())
                    && !find(CombinedColumns.keyOf(part.table(), part.column())).equals(find(expected.key()))) {
                return false;
            }
        }
        return true;
    }

    private String find(String key) {
        String root = key;
        while (parent.containsKey(root)) {
            root = parent.get(root);
        }
        return root;
    }

    private void union(String a, String b) {
        String ra = find(a);
        String rb = find(b);
        if (!ra.equals(rb)) {
            parent.put(ra, rb);
        }
    }
}
