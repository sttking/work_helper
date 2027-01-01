package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.repository.CodeValueRepository;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * mapping 하나의 수기 값을 원하는 목록에 값 단위로 맞춘다 — {@code quvi_code_value} 는 이름에 부모 접두가 없는
 * 자기 이력을 가진 entity 라, 부모가 바뀌었다고 통째로 지우고 다시 세우지 않는다.
 *
 * <p>결과의 (이름, 코드값) 목록은 원하는 목록과 같다. 같은 쌍은 그 행이 그대로 남고, 코드값만 다른 같은 이름은
 * 그 행을 고치며, 나머지만 지우거나 새로 넣는다.
 */
final class ManualValueSync {

    private ManualValueSync() {}

    /** 계약: {@code wanted} 에서는 이름·코드값만 읽는다 — id·mapping·출처는 무시된다. */
    static void sync(CodeValueRepository repository, Long codeMappingId, List<CodeValue> wanted) {
        // 같은 쌍이 먼저 짝을 찾고 나서 이름 짝을 찾는다 — 순서를 섞으면 그대로인 값의 행이 이름만 같은 다른
        // 값을 고치는 데 쓰여, 아무도 바꾸지 않은 행의 updated_at 이 움직인다.
        Map<List<String>, Deque<CodeValue>> byPair = new LinkedHashMap<>();
        for (CodeValue v : repository.findByCodeMappingIdOrderByName(codeMappingId)) {
            byPair.computeIfAbsent(List.of(v.getName(), v.getCodeValue()), k -> new ArrayDeque<>()).add(v);
        }
        List<CodeValue> changed = new ArrayList<>();
        List<CodeValue> unmatched = new ArrayList<>();
        for (CodeValue w : wanted) {
            Deque<CodeValue> same = byPair.get(List.of(w.getName(), w.getCodeValue()));
            CodeValue kept = same == null ? null : same.poll();
            if (kept == null) {
                unmatched.add(w);
            } else if (!CodeAutoValueStore.MANUAL.equals(kept.getSource())) {
                kept.update(null, null, CodeAutoValueStore.MANUAL);
                changed.add(kept);
            }
        }

        Map<String, Deque<CodeValue>> byName = new LinkedHashMap<>();
        byPair.values().forEach(rest -> rest.forEach(v ->
                byName.computeIfAbsent(v.getName(), k -> new ArrayDeque<>()).add(v)));
        for (CodeValue w : unmatched) {
            Deque<CodeValue> sameName = byName.get(w.getName());
            CodeValue renamed = sameName == null ? null : sameName.poll();
            if (renamed != null) {
                renamed.update(null, w.getCodeValue(), CodeAutoValueStore.MANUAL);
                changed.add(renamed);
            } else {
                changed.add(CodeValue.builder()
                        .codeMappingId(codeMappingId)
                        .name(w.getName())
                        .codeValue(w.getCodeValue())
                        .source(CodeAutoValueStore.MANUAL)
                        .build());
            }
        }

        List<CodeValue> removed = new ArrayList<>();
        byName.values().forEach(removed::addAll);
        repository.deleteAll(removed);
        repository.saveAll(changed);
    }
}
