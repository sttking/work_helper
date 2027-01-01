package com.daquv.quvi.service.sl.columnlabel;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — `ColumnHintResolver` 의 hint normalisation:
 *          (1) **column 직접 매칭** — columnHint 가 SL element 의 column 과 정확히 일치하면
 *              그대로 resolve. 매칭 anchor 는 DB column 단일 —
 *              element FQN/name substring 휴리스틱 fallback 은 SMQ 와 함께 폐기되어,
 *              column 으로 resolve 안 되는 hint 는 결과에서 제외된다 (비결정적 매칭 차단),
 *          (2) **rekeyByColumn merge** — 두 hint 가 같은 column 가리키면 column 기준으로
 *              entries 병합,
 *          (3) unresolved hint 는 결과에서 빠진다 (등록 이름 그대로 남으면 SL 밖 column 과
 *              이름만으로 매칭된다),
 *          (4) null/empty guards,
 *          (5) 두 Model 이 같은 이름의 element 를 서로 다른 column 에 실어도 두 column 이 모두 anchor 한다
 *              (element name 은 Model 안에서만 유일하다).
 *          columnHint 정합성 invariant 의 데이터 normalisation 레이어.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: CM-I8
 */
public class ColumnHintResolverTest {

    private final ColumnHintResolver resolver = new ColumnHintResolver(null, null);

    private static Set<String> anchorColumns() {
        return Set.of("req_type", "zpp_nm", "base_date");
    }

    @Test
    public void resolveColumnHintsToColumns_directColumnName_returnsItself() {
        Map<String, String> result = resolver.resolveColumnHintsToColumns(
                Set.of("req_type"), anchorColumns());
        assertThat(result).containsEntry("req_type", "req_type");
    }

    @Test
    public void resolveColumnHintsToColumns_nonColumnHint_omitted() {
        // substring 휴리스틱 폐기: column 으로 직접 resolve 안 되는
        // hint("reqType" 은 element column "req_type" 과 정확히 일치하지 않음)는 제외된다.
        Map<String, String> result = resolver.resolveColumnHintsToColumns(
                Set.of("reqType"), anchorColumns());
        assertThat(result).doesNotContainKey("reqType");
    }

    @Test
    public void resolveColumnHintsToColumns_unknownColumnHint_omitted() {
        Map<String, String> result = resolver.resolveColumnHintsToColumns(
                Set.of("totally_different_key"), anchorColumns());
        assertThat(result).doesNotContainKey("totally_different_key");
    }

    @Test
    public void resolveColumnHintsToColumns_emptyInputs_returnsEmpty() {
        assertThat(resolver.resolveColumnHintsToColumns(Set.of(), anchorColumns())).isEmpty();
        assertThat(resolver.resolveColumnHintsToColumns(Set.of("reqType"), Set.of())).isEmpty();
        assertThat(resolver.resolveColumnHintsToColumns(null, anchorColumns())).isEmpty();
    }

    @Test
    public void resolveColumnHintsToColumns_onlyDirectColumnResolves() {
        // 사용자가 reqType (camelCase) 와 req_type (snake_case) 모두 등록한 케이스 —
        // column 직접 매칭만 남으므로 req_type 만 resolve, reqType 은 제외 (substring 폐기)
        Map<String, String> result = resolver.resolveColumnHintsToColumns(
                Set.of("reqType", "req_type"), anchorColumns());
        assertThat(result).containsEntry("req_type", "req_type");
        assertThat(result).doesNotContainKey("reqType");
    }

    @Test
    public void buildAnchorColumns_sameColumnNameInTwoTables_keepsBothColumns() {
        SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
        SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
        SemanticTable tableA = mock(SemanticTable.class);
        SemanticTable tableB = mock(SemanticTable.class);
        when(tableA.getTableId()).thenReturn(1L);
        when(tableB.getTableId()).thenReturn(2L);
        when(tableRepository.findByVersionIdOrderByNameAsc(7L)).thenReturn(List.of(tableA, tableB));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(7L, List.of(1L, 2L))).thenReturn(List.of(
                SemanticColumn.builder().versionId(7L).tableId(1L).name("지점명").column("br_nm").build(),
                SemanticColumn.builder().versionId(7L).tableId(2L).name("지점명").column("branch_name").build()));
        ColumnHintResolver slResolver = new ColumnHintResolver(tableRepository, columnRepository);

        Map<String, String> result = slResolver.resolveColumnHintsToColumns(
                Set.of("br_nm", "branch_name"), slResolver.buildAnchorColumns(7L));

        assertThat(result).containsEntry("br_nm", "br_nm").containsEntry("branch_name", "branch_name");
    }

    @Test
    public void rekeyByColumn_mergesEntriesUnderSameColumn() {
        Map<String, Map<String, Object>> columnHintMap = new LinkedHashMap<>();
        Map<String, Object> bucketA = new HashMap<>();
        bucketA.put("개인선물발송", "GI");
        Map<String, Object> bucketB = new HashMap<>();
        bucketB.put("법인선물발송", "BG");
        columnHintMap.put("reqType", bucketA);
        columnHintMap.put("req_type", bucketB);

        Map<String, String> columnHintToColumn = Map.of("reqType", "req_type", "req_type", "req_type");

        Map<String, Map<String, Object>> result = resolver.rekeyByColumn(columnHintMap, columnHintToColumn);
        assertThat(result).containsKey("req_type");
        assertThat(result.get("req_type")).containsEntry("개인선물발송", "GI");
        assertThat(result.get("req_type")).containsEntry("법인선물발송", "BG");
    }

    @Test
    public void rekeyByColumn_unresolvedColumnHint_dropped() {
        Map<String, Map<String, Object>> columnHintMap = new LinkedHashMap<>();
        columnHintMap.put("legacyKey", Map.of("name", "value"));

        Map<String, Map<String, Object>> result = resolver.rekeyByColumn(columnHintMap, Map.of());
        assertThat(result).isEmpty();
    }
}
