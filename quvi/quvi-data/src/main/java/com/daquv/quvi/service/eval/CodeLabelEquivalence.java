package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.eval.spill.Cursor;
import com.daquv.quvi.service.eval.spill.SpillScope;
import com.daquv.quvi.service.eval.spill.Spools;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.UnaryOperator;

/**
 * 코드값과 그 이름(Code Mapping 라벨)을 같은 값으로 보고 gold·pred 컬럼 벡터를 견준다.
 *
 * <p>컬럼 한 쌍의 모든 값이 사전 하나의 코드 또는 이름일 때만 그 사전으로 양쪽을 이름으로 바꿔 본다 — 어느 컬럼이
 * 코드 컬럼인지는 SQL 모양이 아니라 값이 정한다. 전역 사전 하나로 모든 셀을 바꾸면 우연히 같은 키에 엉뚱한 이름이
 * 붙어 거짓 통과가 난다.
 */
final class CodeLabelEquivalence {

    // 코드값 읽기(codeOf) → 정규화된 이름
    private final List<Map<String, Object>> dictionaries;
    private final List<Set<Object>> labels;
    // 모든 사전의 코드·이름 — 어느 사전에도 없는 값이 나오면 그 컬럼은 어떤 사전으로도 맞지 않는다
    private final Set<String> anyCode = new HashSet<>();
    private final Set<Object> anyLabel = new HashSet<>();

    private CodeLabelEquivalence(List<Map<String, Object>> dictionaries) {
        this.dictionaries = dictionaries;
        this.labels = new ArrayList<>(dictionaries.size());
        for (Map<String, Object> d : dictionaries) {
            labels.add(new HashSet<>(d.values()));
            anyCode.addAll(d.keySet());
            anyLabel.addAll(d.values());
        }
    }

    /**
     * @param normalize 벡터 값에 쓰는 것과 같은 정규화 — 사전의 이름을 같은 규칙으로 맞춘다
     * @return 옵션이 꺼졌거나 사전이 없으면 null
     */
    static CodeLabelEquivalence of(EvalOptions options, UnaryOperator<Object> normalize) {
        if (!Boolean.TRUE.equals(options.getCodeLabelEquivalent())) {
            return null;
        }
        List<Map<String, String>> raw = options.getCodeDictionaries();
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> dictionaries = new ArrayList<>(raw.size());
        for (Map<String, String> source : raw) {
            Map<String, Object> d = new LinkedHashMap<>();
            source.forEach((code, label) -> d.put(codeOf(code), normalize.apply(label)));
            dictionaries.add(d);
        }
        return new CodeLabelEquivalence(dictionaries);
    }

    /** 코드값은 이름으로 바꾸고 이름은 그대로 둔다. */
    Object canonical(int dictionary, Object normalized) {
        if (normalized == null) return null;
        Object label = dictionaries.get(dictionary).get(codeOf(normalized));
        return label != null ? label : normalized;
    }

    // 코드를 읽는 방식은 역라벨과 같은 codeKey 하나다 — 두 Code Mapping 경로가 무엇을 코드로 보는지 갈리면 역라벨이 못 짚은
    // 숫자 코드 컬럼(상수, CASE … THEN 1)이 여기서도 코드로 안 보여 거짓 Fail 이 남는다. 정규화가 숫자를 Double 로 주므로
    // 정수 컬럼이 내는 글자("1", "1.0" 아님)로 되돌린 뒤 넘긴다. 글자는 글자 그대로라 앞자리 0 은 지켜진다("007" 과 숫자 7 은
    // 다른 코드).
    private static String codeOf(Object value) {
        // 15 자리를 넘는 정수 코드는 정규화가 정확한 꼴(BigDecimal)로 둔다 — double 로 되돌리면 다른 코드가 된다.
        if (value instanceof Number n && !(value instanceof BigDecimal) && Double.isFinite(n.doubleValue())) {
            return CodeMappingService.codeKey(BigDecimal.valueOf(n.doubleValue()));
        }
        return CodeMappingService.codeKey(value);
    }

    private boolean inDictionary(int dictionary, Set<Object> values) {
        Map<String, Object> codes = dictionaries.get(dictionary);
        Set<Object> names = labels.get(dictionary);
        for (Object v : values) {
            if (!names.contains(v) && !codes.containsKey(codeOf(v))) return false;
        }
        return true;
    }

    /**
     * @return 두 벡터를 이름 쪽으로 맞춰 {@code matches} 가 참인 첫 사전의 번호. 없으면 -1
     */
    int firstMatch(List<Object> gold, List<Object> pred, BiPredicate<List<Object>, List<Object>> matches,
                   SpillScope scope) {
        Set<Object> goldValues = distinct(gold);
        Set<Object> predValues = distinct(pred);
        if (goldValues == null || predValues == null) return -1;
        for (int i = 0; i < dictionaries.size(); i++) {
            if (!inDictionary(i, goldValues) || !inDictionary(i, predValues)) continue;
            List<Object> g = canonicalVector(i, gold, scope);
            List<Object> p = canonicalVector(i, pred, scope);
            try {
                if (matches.test(g, p)) return i;
            } finally {
                Spools.discard(g);
                Spools.discard(p);
            }
        }
        return -1;
    }

    private List<Object> canonicalVector(int dictionary, List<Object> vector, SpillScope scope) {
        List<Object> out = Spools.newValues(scope);
        try (Cursor<Object> c = Cursor.of(vector)) {
            while (c.hasNext()) out.add(canonical(dictionary, c.next()));
        }
        return out;
    }

    // null 은 어느 사전에도 없지만 코드 컬럼에도 빈칸은 있다 — 값 종류에서 뺀다.
    // 값 종류 수로 끊지 않는다 — 고정 상한은 큰 사전(계좌·지점 코드)의 코드 컬럼을 거짓 Fail 로 남긴다. 어느 사전에도 없는
    // 값에서 멈추므로 모으는 값은 사전에 있는 코드·이름뿐이다.
    private Set<Object> distinct(List<Object> vector) {
        Set<Object> out = new HashSet<>();
        try (Cursor<Object> c = Cursor.of(vector)) {
            while (c.hasNext()) {
                Object v = c.next();
                if (v == null || !out.add(v)) continue;
                if (!anyLabel.contains(v) && !anyCode.contains(codeOf(v))) return null;
            }
        }
        return out;
    }
}
