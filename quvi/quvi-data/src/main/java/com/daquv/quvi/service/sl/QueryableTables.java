package com.daquv.quvi.service.sl;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;

import lombok.RequiredArgsConstructor;

/**
 * 질의 쪽이 보는 semantic table — INCLUDED semantic column 이 하나도 없는 semantic table 은 질의 쪽 어디에도 없다(semantic table
 * 검색, 그 검색을 맞추는 튜닝, Eval Case 로 만드는 Training Example). manifest 위에서 같은 판정을 하는 자리는
 * {@code SemanticSchemaBuilder#hasQueryableColumns} 다 — manifest 에는 활성 semantic column 만 실리므로 두 판정은 같다.
 *
 * <p>함정: 편집 쪽은 이걸 쓰지 않는다 — 가린 semantic table 에 걸린 Expression·Join 을 모른 채 같은 것을 새로 만든다.
 */
@Service
@RequiredArgsConstructor
public class QueryableTables {

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;

    /** @param all 이 Version 의 semantic table 전부, 이름 순 */
    public record Split(List<SemanticTable> all, Set<Long> hidden) {

        public List<SemanticTable> queryable() {
            return all.stream().filter(t -> !hidden.contains(t.getTableId())).toList();
        }

        public Set<String> hiddenNames() {
            Set<String> names = new LinkedHashSet<>();
            all.stream().filter(t -> hidden.contains(t.getTableId())).forEach(t -> names.add(t.getName()));
            return names;
        }
    }

    public Split of(Long versionId) {
        return split(tableRepository.findByVersionIdOrderByNameAsc(versionId),
                columnRepository.findByVersionIdOrderByNameAsc(versionId));
    }

    public static Split split(List<SemanticTable> tables, List<SemanticColumn> columns) {
        Set<Long> shown = new HashSet<>();
        for (SemanticColumn c : columns) {
            if (c.getVisibility() == null || !c.getVisibility().isInactive()) {
                shown.add(c.getTableId());
            }
        }
        Set<Long> hidden = new HashSet<>();
        for (SemanticTable t : tables) {
            if (!shown.contains(t.getTableId())) {
                hidden.add(t.getTableId());
            }
        }
        return new Split(tables, hidden);
    }
}
