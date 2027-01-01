package com.daquv.quvi.service.sl.columnlabel;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.dto.codemapping.CandidateTableColumnDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — `ColumnHintResolver#listCandidateColumns` 의 정량 보증:
 *          columnHint 자동완성 후보는 (1) 활성(INCLUDED) element만, EXCLUDED/DEPRECATED 제외,
 *          (2) blank column 제외, (3) 중복 제거(distinct), (4) version에 element 없으면 빈 List.
 *          columnHint 는 DB column 기준이므로 후보 집합도 element name이 아닌 column이어야 한다.
 *          (columnHint 정합성)
 *          조합 컬럼 후보는 model 이름이 아니라 물리 테이블 이름으로 — 조합 컬럼은 실행 SQL 의 물리 테이블로 맞춘다.
 */
@ExtendWith(MockitoExtension.class)
public class ColumnHintResolverCandidateColumnsTest {

    @Mock
    private SemanticTableRepository tableRepository;
    @Mock
    private SemanticColumnRepository columnRepository;
    @InjectMocks
    private ColumnHintResolver resolver;

    private static final Long VERSION_ID = 7L;

    private static SemanticTable tableWithId(Long id) {
        SemanticTable m = mock(SemanticTable.class);
        lenient().when(m.getTableId()).thenReturn(id);
        return m;
    }

    private static SemanticColumn element(String column, ColumnVisibility type) {
        return SemanticColumn.builder()
                .versionId(VERSION_ID)
               .tableId(1L)
                .name(column == null ? "n" : column)
                .visibility(type)
                .column(column)
                .build();
    }

    private void stubColumns(List<SemanticColumn> elements) {
        // mock 모델은 외부 when() 인자로 직접 넘기지 않는다 (중첩 stubbing → UnfinishedStubbing).
        SemanticTable model = tableWithId(1L);
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L)))
                .thenReturn(elements);
    }

    @Test
    public void listCandidateColumns_excludesInactiveVisibilities() {
        // Given: INCLUDED + EXCLUDED + DEPRECATED 혼재
        stubColumns(List.of(
                element("bank_nm", ColumnVisibility.INCLUDED),
                element("legacy_col", ColumnVisibility.EXCLUDED),
                element("old_col", ColumnVisibility.DEPRECATED)));

        // When
        List<String> columns = resolver.listCandidateColumns(VERSION_ID);

        // Then: INCLUDED column만 후보
        assertThat(columns).containsExactly("bank_nm");
    }

    @Test
    public void listCandidateColumns_dedupsAndSkipsBlankColumns() {
        // Given: 동일 column 중복 + blank/null column
        stubColumns(List.of(
                element("acct_no", ColumnVisibility.INCLUDED),
                element("acct_no", ColumnVisibility.INCLUDED),
                element("  ", ColumnVisibility.INCLUDED),
                element(null, ColumnVisibility.INCLUDED),
                element("cust_id", ColumnVisibility.INCLUDED)));

        // When
        List<String> columns = resolver.listCandidateColumns(VERSION_ID);

        // Then: distinct, blank 제외
        assertThat(columns).containsExactly("acct_no", "cust_id");
    }

    @Test
    public void listCandidateColumns_nullVersion_returnsEmpty() {
        assertThat(resolver.listCandidateColumns(null)).isEmpty();
    }

    @Test
    public void listCandidateColumns_noTables_returnsEmpty() {
        // Given: version에 model 없음
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());

        // When / Then
        assertThat(resolver.listCandidateColumns(VERSION_ID)).isEmpty();
    }

    @Test
    public void listCandidateTableColumns_usesPhysicalTableNotTableName() {
        SemanticTable acct = tableWithId(1L);
        lenient().when(acct.getTableName()).thenReturn("TB_ACCT");
        lenient().when(acct.getName()).thenReturn("계좌");
        SemanticTable derived = tableWithId(2L);
        lenient().when(derived.getTableName()).thenReturn(null);
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(acct, derived));
        SemanticColumn fromDerived = SemanticColumn.builder().versionId(VERSION_ID).tableId(2L)
                .name("x").visibility(ColumnVisibility.INCLUDED).column("PDCD").build();
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L, 2L)))
                .thenReturn(List.of(
                        element("PDLN_CD", ColumnVisibility.INCLUDED),
                        element("pdln_cd", ColumnVisibility.INCLUDED),
                        element("OLD_CD", ColumnVisibility.EXCLUDED),
                        fromDerived));

        List<CandidateTableColumnDto> candidates = resolver.listCandidateTableColumns(VERSION_ID);

        // 대소문자만 다른 같은 컬럼은 하나, 숨긴 element·테이블 없는 model 은 빠진다
        assertThat(candidates).containsExactly(new CandidateTableColumnDto("TB_ACCT", "PDLN_CD", "계좌"));
    }
}
