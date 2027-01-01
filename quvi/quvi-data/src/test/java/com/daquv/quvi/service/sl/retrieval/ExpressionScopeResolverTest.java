package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.ColumnRef;
import com.daquv.quvi.service.sl.expr.ExprReferences;

/**
 * Purpose: incident — 2026-06-15 cross-model expression 누출. Workflow 7327b952 ("작년 증권계좌
 *          평균 잔액은?", 단일 테이블 gold) 에서 선택 모델 {@code aicfo_get_cash_position} scope 에
 *          {@code curr_cd}·{@code view_dv} 같은 공유 컬럼명으로 타 모델 expression 이 대량 진입했다.
 *          원인은 top-K 가 아니라 {@code SemanticSchemaBuilder} 의 토큰 문자비교 scope
 *          필터. 본 resolver 는 analyze_sql references 로 정밀 scope 해 누출을 제거한다.
 *
 *          판정 규칙(expression scope):
 *          (1) tables 있음 → 선택 모델 테이블이면 keep, 타 테이블만이면 drop,
 *          (2) tables 없음(스칼라 조각) → qualified 컬럼은 그 qualifier 테이블이 선택 모델이어야 keep
 *              (공유 컬럼명이어도 `table.col` qualifier 가 타 모델이면 drop), unqualified 컬럼은 컬럼명이
 *              선택 모델 element 면 keep,
 *          (3) 근거 없음(index miss / 빈 refs) → keep (graceful degradation).
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SLR-I10
 */
@ExtendWith(MockitoExtension.class)
class ExpressionScopeResolverTest {

    private static final long VERSION_ID = 567L;
    private static final Long UNIVERSE_SOURCE_ID = 55L;
    private static final String SELECTED = "aicfo_get_cash_position";
    private static final String OTHER = "branchq_get_all_exg_rate";

    @Mock
    private ExpressionReferenceIndexLoader referenceIndexLoader;
    @Mock
    private SemanticTableRepository tableRepository;
    @Mock
    private SemanticColumnRepository columnRepository;

    private ExpressionScopeResolver resolver() {
        return new ExpressionScopeResolver(referenceIndexLoader, tableRepository, columnRepository);
    }

    @Test
    @DisplayName("공유 컬럼명으로 끌려온 타 모델 expression 은 scope 에서 제거되고 legit 만 남는다")
    void dropsCrossTableLeakKeepsLegit() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(model(SELECTED, 1L), model(OTHER, 2L)));
        // 선택 모델(1) element: cash_amt, 공유 curr_cd, cntrct_amt(타 모델과도 동명)
        // 타 모델(2) 카탈로그: view_dv, exg_rate, trsc_dt, (공유 cntrct_amt)
        when(columnRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(element("cash_amt", 1L), element("curr_cd", 1L), element("cntrct_amt", 1L),
                        element("view_dv", 2L), element("exg_rate", 2L),
                        element("trsc_dt", 2L), element("cntrct_amt", 2L)));

        String legitTable = "SUM(cash_amt)";          // 규칙1 keep: 선택 모델 FROM
        String leakTable = "AVG(exg_rate)";           // 규칙1 drop: 타 모델만 FROM
        String legitFragment = "ROUND(curr_cd, 2)";   // 규칙2 keep: unqualified, 선택 모델 element
        String leakFragment = "MAX(view_dv)";         // 규칙2 drop: unqualified, 타 모델 카탈로그에만 있음
        String leakQualified =                        // 규칙2 drop: 공유 컬럼명이지만 qualifier 가 타 모델
                "SUM(branchq_get_all_exg_rate.cntrct_amt)";
        String leakBareForeign =                      // 규칙2 drop: FROM 없는 projection, trsc_dt 가 타 모델 컬럼
                "SELECT com_nm, LEFT(trsc_dt,6) AS m";
        String unknownFragment = "FOO(mystery_col)";  // 규칙2 keep(graceful): 어느 모델에도 없는 컬럼
        String noEvidence = "COUNT(*)";               // 규칙3 keep: index miss

        Map<String, ExprReferences> index = new LinkedHashMap<>();
        index.put(legitTable, refs(Set.of(SELECTED), new ColumnRef(SELECTED, "cash_amt")));
        index.put(leakTable, refs(Set.of(OTHER), new ColumnRef(OTHER, "curr_cd")));
        index.put(legitFragment, refs(Set.of(), new ColumnRef(null, "curr_cd")));
        index.put(leakFragment, refs(Set.of(), new ColumnRef(null, "view_dv")));
        index.put(leakQualified, refs(Set.of(), new ColumnRef(OTHER, "cntrct_amt")));
        index.put(leakBareForeign, refs(Set.of(),
                new ColumnRef(null, "cash_amt"), new ColumnRef(null, "trsc_dt")));
        index.put(unknownFragment, refs(Set.of(), new ColumnRef(null, "mystery_col")));
        // noEvidence 는 index 에 일부러 넣지 않음 (miss → keep).
        when(referenceIndexLoader.load(VERSION_ID, null)).thenReturn(index);

        Set<String> result = resolver().inScopeBodies(VERSION_ID,
                List.of(legitTable, leakTable, legitFragment, leakFragment, leakQualified,
                        leakBareForeign, unknownFragment, noEvidence),
                List.of(SELECTED));

        assertThat(result).containsExactlyInAnyOrder(legitTable, legitFragment, unknownFragment, noEvidence);
        assertThat(result).doesNotContain(leakTable, leakFragment, leakQualified, leakBareForeign);
    }

    @Test
    @DisplayName("파싱 실패(빈 refs) expression 은 본문 테이블명으로 판정 — 타 모델 테이블명이면 drop")
    void dropsParseFailedForeignTemplateByTableName() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(model(SELECTED, 1L), model(OTHER, 2L)));
        when(columnRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(element("cash_amt", 1L), element("exg_rate", 2L)));

        // incident: aicfo_get_cash_position WHERE view_dv='외화' 가 acct_info scope 에 누출 (parse 실패 → 빈 refs)
        String foreignTemplate = OTHER + " WHERE curr_cd = 'USD'";      // 빈 refs + 타 모델 테이블명 → drop
        String selectedTemplate = SELECTED + " WHERE view_dv = '수시'";  // 빈 refs + 선택 모델 테이블명 → keep
        String noTableName = "WHERE reg_dt = '20260101'";              // 빈 refs + 모델명 없음 → keep(graceful)

        Map<String, ExprReferences> index = new LinkedHashMap<>();
        index.put(foreignTemplate, refs(Set.of()));    // 빈 refs = parse 실패 흉내
        index.put(selectedTemplate, refs(Set.of()));
        index.put(noTableName, refs(Set.of()));
        when(referenceIndexLoader.load(VERSION_ID, null)).thenReturn(index);

        Set<String> result = resolver().inScopeBodies(VERSION_ID,
                List.of(foreignTemplate, selectedTemplate, noTableName), List.of(SELECTED));

        assertThat(result).containsExactlyInAnyOrder(selectedTemplate, noTableName);
        assertThat(result).doesNotContain(foreignTemplate);
    }

    @Test
    @DisplayName("분석기를 못 얻어 reference 인덱스가 실패해도 전체 통과가 아니라 본문 테이블명으로 판정한다")
    void judgesByBodyNameWhenReferenceIndexFails() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(model(SELECTED, 1L), model(OTHER, 2L)));
        when(columnRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(element("cash_amt", 1L), element("exg_rate", 2L)));
        when(referenceIndexLoader.load(VERSION_ID, null)).thenThrow(new IllegalStateException("analyzer unavailable"));

        String foreign = "SELECT AVG(exg_rate) FROM " + OTHER;          // 타 semantic table 이름만 → drop
        String selected = "SELECT SUM(cash_amt) FROM " + SELECTED;      // 선택 semantic table 이름 → keep
        String commentOnly = "/* " + OTHER + " 참고 */ SUM(cash_amt)";   // 주석의 이름은 근거 아님 → keep
        String noName = "SUM(cash_amt)";                                // 이름 없음 → keep

        Set<String> result = resolver().inScopeBodies(VERSION_ID,
                List.of(foreign, selected, commentOnly, noName), List.of(SELECTED));

        assertThat(result).containsExactlyInAnyOrder(selected, commentOnly, noName);
    }

    @Test
    @DisplayName("선택 모델을 못 풀면(또는 비면) 전체를 통과시킨다 — scope 미적용 안전 경로")
    void passthroughWhenSelectionUnresolved() {
        // 선택 이름과 일치하는 모델이 없음 → partitionTables 의 selected 빈 결과 → passthrough.
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(model(OTHER, 2L)));

        List<String> bodies = List.of("SUM(cash_amt)", "AVG(exg_rate)");
        Set<String> result = resolver().inScopeBodies(VERSION_ID, bodies, List.of(SELECTED));

        assertThat(result).containsExactlyInAnyOrderElementsOf(bodies);
    }

    @Test
    @DisplayName("선택 모델 목록이 비면 통과")
    void passthroughWhenNoSelectedTables() {
        Set<String> result = resolver().inScopeBodies(VERSION_ID,
                List.of("SUM(cash_amt)"), List.of());
        assertThat(result).containsExactly("SUM(cash_amt)");
    }

    /**
     * Purpose: boundary — 의도된 구조적 한계 pin. expression↔model ownership 이 스키마에 없으므로
     * (expression = version 단위 flat pool), 선택·타 모델 양쪽 element 에 존재하는 *진짜 공유 컬럼*을
     * qualifier 없이 참조하는 조각은 선택 모델에도 실제 적용 가능 → KEEP 이 맞다. drop 하려면 ownership
     * 데이터가 필요한데 없다. 이 동작을 못박아 미래 변경이 조용히 force-drop 으로 뒤집는 것을 막는다.
     * (위 incident 테스트는 *foreign-only* 컬럼/ *qualified* 공유 컬럼의 drop 을 검증 — 본 테스트는
     * 그 경계 밖, *unqualified 진짜 공유* 컬럼의 keep 을 검증한다.)
     */
    @Test
    @DisplayName("unqualified 진짜 공유 컬럼(선택+타 모델 양쪽 element) 조각은 KEEP — 의도된 구조적 한계")
    void keepsUnqualifiedTrulySharedColumnByDesign() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(model(SELECTED, 1L), model(OTHER, 2L)));
        // cntrct_amt 는 선택 모델(1)·타 모델(2) 양쪽 catalog 에 존재 — 진짜 공유 컬럼.
        when(columnRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(element("cash_amt", 1L), element("cntrct_amt", 1L),
                        element("exg_rate", 2L), element("cntrct_amt", 2L)));

        // FROM 없는 projection 조각 + unqualified 공유 컬럼. analyze 가 qualifier 를 못 주므로
        // (table=null) cross-model 여부 Undecidable → 선택 모델에도 적용 가능한 것으로 보아 keep.
        String sharedFragment = "SUM(cntrct_amt)";
        Map<String, ExprReferences> index = new LinkedHashMap<>();
        index.put(sharedFragment, refs(Set.of(), new ColumnRef(null, "cntrct_amt")));
        when(referenceIndexLoader.load(VERSION_ID, null)).thenReturn(index);

        Set<String> result = resolver().inScopeBodies(VERSION_ID,
                List.of(sharedFragment), List.of(SELECTED));

        // 의도된 구조적 한계: 진짜 공유 컬럼 조각은 drop 하지 않는다 (force-drop 금지).
        assertThat(result).containsExactly(sharedFragment);
    }

    /**
     * Purpose: refactor-safety — {@code inScopeExpressions} 는 {@code inScopeBodies} 위에 얹힌
     * map-list wrapper(GetTableHandler / ExpressionRetrievalApplier 가 공유)다. body 추출·통과 시
     * 동일 reference 반환(누출 없음 단축)·비-String expr 무시의 behavior-level 계약을 잠근다.
     * {@code verify(mock)} 미사용.
     */
    @Test
    @DisplayName("inScopeExpressions: 타 모델 expr map 은 제거하고 in-scope 만, 비-String expr 은 무시한다")
    void inScopeExpressionsDropsForeignMapsAndIgnoresNonStringExpr() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(model(SELECTED, 1L), model(OTHER, 2L)));
        when(columnRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(element("cash_amt", 1L), element("exg_rate", 2L)));

        String legit = "SUM(cash_amt)";   // 규칙1 keep: 선택 모델 FROM
        String leak = "AVG(exg_rate)";    // 규칙1 drop: 타 모델만 FROM
        Map<String, ExprReferences> index = new LinkedHashMap<>();
        index.put(legit, refs(Set.of(SELECTED), new ColumnRef(SELECTED, "cash_amt")));
        index.put(leak, refs(Set.of(OTHER), new ColumnRef(OTHER, "exg_rate")));
        when(referenceIndexLoader.load(VERSION_ID, null)).thenReturn(index);

        Map<String, Object> legitMap = Map.of("expr", legit, "description", "in");
        Map<String, Object> leakMap = Map.of("expr", leak, "description", "leak");
        Map<String, Object> noExprMap = Map.of("description", "no expr key"); // body 아님 → 무시
        List<Map<String, Object>> exprMaps = List.of(legitMap, leakMap, noExprMap);

        List<Map<String, Object>> result =
                resolver().inScopeExpressions(VERSION_ID, exprMaps, List.of(SELECTED), null);

        // leak drop + noExpr 무시, 원래 순서 보존된 in-scope map 만.
        assertThat(result).containsExactly(legitMap);
    }

    @Test
    @DisplayName("inScopeExpressions: 전부 통과(scope 미적용 포함)면 입력 리스트를 동일 reference 로 반환")
    void inScopeExpressionsReturnsSameListWhenNothingDropped() {
        // 선택 모델 목록이 비면 scope 미적용 → 전체 통과 → 누출 없음 단축 경로(동일 reference).
        List<Map<String, Object>> exprMaps = List.of(Map.of("expr", "SUM(cash_amt)"));
        List<Map<String, Object>> result =
                resolver().inScopeExpressions(VERSION_ID, exprMaps, List.of(), null);
        assertThat(result).isSameAs(exprMaps);
    }

    private static SemanticTable model(String name, long id) {
        // tableId 는 @GeneratedValue 라 builder 로 못 넣음 — reflection 으로 세팅 (SlTestFixtures 패턴).
        SemanticTable m = SemanticTable.builder().versionId(VERSION_ID).universeSourceId(UNIVERSE_SOURCE_ID).name(name).tableName(name).build();
        ReflectionTestUtils.setField(m, "tableId", id);
        return m;
    }

    private static SemanticColumn element(String column, long tableId) {
        return SemanticColumn.builder()
                .versionId(VERSION_ID)
               .tableId(tableId).name(column).column(column).visibility(ColumnVisibility.INCLUDED).build();
    }

    private static ExprReferences refs(Set<String> tables, ColumnRef... columns) {
        return new ExprReferences(new HashSet<>(tables), List.of(columns));
    }
}
