package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprReferences;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.ReferencesInputs;
import com.daquv.quvi.util.Hashes;

/**
 * Gold SQL 한 문장의 references 를 호출 사이에 두는 자리 — 키는 versionId 가 아니라 references 를 정하는 입력 전부
 * (문장, 방언, manifest 중 참조 추출이 읽는 것)다. 입력이 달라지면 키가 달라져 걸리지 않으므로 무효화가 없다.
 *
 * <p>계약: 돌려주는 값은 불변이다 — 같은 객체가 다음 호출에도 나간다.
 */
final class GoldSqlReferenceMemo {

    // 한 version 의 Eval Case 가 이보다 많으면 순서대로 훑는 LRU 가 매번 다 밀어내 걸리지 않는다 — 넉넉히 둔다.
    // entry 는 지문 두 개와 references 뿐이라 작다.
    private static final int MAX_ENTRIES = 8192;

    private record Key(ReferencesInputs inputs, String goldSqlDigest) {
    }

    private final Map<Key, ExprReferences> byKey = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Key, ExprReferences> eldest) {
                    return size() > MAX_ENTRIES;
                }
            });

    /** @return 없으면 null */
    ExprReferences get(ReferencesInputs inputs, String goldSql) {
        return byKey.get(new Key(inputs, digest(goldSql)));
    }

    /** @return 둔 값 — {@code refs} 의 불변 사본이다 */
    ExprReferences put(ReferencesInputs inputs, String goldSql, ExprReferences refs) {
        ExprReferences frozen = new ExprReferences(Set.copyOf(refs.tables()), List.copyOf(refs.columns()));
        byKey.put(new Key(inputs, digest(goldSql)), frozen);
        return frozen;
    }

    private static String digest(String text) {
        return Hashes.sha256Hex(text);
    }
}
