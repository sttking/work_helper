package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.sl.codemapping.CodeMappingLoader;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.CombinedColumns;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier.Evidence;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 조립 문장의 결과도 단일 문장과 같은 역매핑을 받는다. 적재 계보가 적재 컬럼을 물리 컬럼으로
 * 옮겨, 추출 문장이 이어 붙인 조합 코드, 서로 다른 적재에서 온 조각을 조립 문장이 이어 붙인 조합 코드, 같은 이름의
 * 적재 컬럼이 여럿인 경우의 소속까지 가린다. 집합연산이 든 추출의 적재 컬럼은 값이 모든 갈래에서 오므로 라벨을 달지 않는다.
 * 조립 문장이 {@code *} 로 읽은 컬럼도 그 적재의 계보만 따르고, 계보가 없으면 다른 적재나 이름에서 라벨을 빌리지 않는다.
 * 조립 문장이 집계·윈도우·CASE 로 만든 값은 코드가 아니므로 헤더 이름이 코드 컬럼과 같아도 라벨을 달지 않는다.
 *
 * <p>추출·조립 문장은 실제 분석기로 읽는다 — 손으로 넣은 되짚기로는 분석기 → 계보 → 역매핑의 계약이 잠기지 않는다.
 *
 * Rule: CM-I7, CM-I11, CM-I15, CM-I19, FED-I7.1
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("federation 조립 결과의 역매핑")
class FederationAssemblyReverseCodeMappingTest {

    private static final String WF = "wf-1";
    private static final String USER = "user-1";
    private static final Long VERSION = 7L;

    @Mock
    private CodeMappingService codeMappingService;

    @Mock
    private JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;

    @Mock
    private SqlExecutor sqlExecutor;

    @Mock
    private FederationSubstrate substrate;

    private final LoadLineageRegistry registry = new LoadLineageRegistry();
    private ReverseCodeMappingApplier applier;

    @BeforeEach
    void setUp() {
        applier = new ReverseCodeMappingApplier(new CodeMappingLoader(codeMappingService), joinAdjacencyIndexLoader);
        Map<String, Map<String, String>> reverse = new LinkedHashMap<>();
        reverse.put("PRODUCT_CODE", new LinkedHashMap<>(Map.of("1020A001", "정기예금 1년")));
        reverse.put("STAT_CD", new LinkedHashMap<>(Map.of("01", "정상")));
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION)).thenReturn(reverse);
    }

    private void combined(String columns) {
        when(codeMappingService.loadCombinedByVersion(VERSION)).thenReturn(List.of(
                new CodeMappingService.CombinedMapping("PRODUCT_CODE", CombinedColumns.parse(columns))));
    }

    private void extract(String loadName, String semanticTableName, String sql) {
        SqlAnalyzer.Analysis a = SqlAnalyzer.analyze(sql, "postgres", null, false);
        registry.recordExtraction(WF, loadName, semanticTableName, a.selectAliasTrace(), a.selectSourceTables(),
                new SelectAliasTrace.Concatenations(a.selectConcatenations(), a.columnEqualities(),
                        a.codeValueTrace(), a.setOperation(), a.changedHeaders()));
    }

    // 집합연산 판정은 실행 core 가 한다 — 계보를 직접 기록하지 않고 추출을 돌려 남긴다.
    private void runExtraction(String loadName, String semanticTableName, String sql, String... columns) {
        when(substrate.getSliceMaxRows()).thenReturn(100);
        when(substrate.openSliceSink(WF, loadName)).thenReturn(mock(FederationSliceSink.class));
        // when(...) 으로 다시 걸면 앞 추출의 답이 null 인자로 불린다.
        doAnswer(inv -> {
            FederationSliceSink sink = inv.getArgument(5);
            sink.open(Arrays.stream(columns).map(c -> new ColumnHeader(c, ColumnType.VARCHAR)).toList());
            return 0L;
        }).when(sqlExecutor).executeForFederationStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any());
        SqlAnalyzer.Analysis a = SqlAnalyzer.analyze(sql, "postgres", null, false);
        new FederationQueryExecutor(sqlExecutor, substrate, null, null, null, null, registry,
                BeanProviders.absent(), BeanProviders.absent())
                .extractAndLoad(WF, USER, ConnectionFixtures.createPostgresConnection(),
                        new FederationQueryExecutor.Extraction(ExecutableSqlFixtures.of(sql), loadName,
                                semanticTableName, a.maskingAliasTrace()),
                        a.selectAliasTrace(), a.selectSourceTables(),
                        new SelectAliasTrace.Concatenations(a.selectConcatenations(), a.columnEqualities(),
                        a.codeValueTrace(), a.setOperation(), a.changedHeaders()), null);
    }

    private Object assembleFirstCell(String assemblySql, Object cell) {
        return assembleFirstCell(assemblySql, cell, false);
    }

    private Object assembleFirstCell(String assemblySql, Object cell, boolean hop) {
        SqlAnalyzer.Analysis a = SqlAnalyzer.analyze(assemblySql, "duckdb", null, false);
        String header = a.selectAliasTrace().keySet().stream().findFirst()
                .orElseGet(() -> a.selectConcatenations().keySet().iterator().next());
        return assembleCell(assemblySql, header, cell, hop);
    }

    private Object assembleCell(String assemblySql, String header, Object cell, boolean hop) {
        SqlServiceFactory analyzers = mock(SqlServiceFactory.class);
        when(analyzers.createSqlAnalysis(any(), any(), any(), any())).thenReturn(new SqlAnalysisService(null, "duckdb"));
        FederationQueryExecutor.AssemblyPlan plan = new FederationQueryExecutor(sqlExecutor, substrate, analyzers, null,
                null, null, registry, BeanProviders.absent(), BeanProviders.absent()).analyzeAssembly(USER, assemblySql);
        LoadLineageRegistry.PhysicalTrace physical = registry.toPhysical(WF, assemblySql, plan.selectAliasTrace(),
                plan.selectSourceTables(), plan.concatenations(), plan.references());
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{cell});
        SqlResult result = new SqlResult(List.of(new ColumnHeader(header, ColumnType.VARCHAR)), rows);
        applier.apply(USER, VERSION, new Evidence(physical.aliasTrace(), physical.concatenations(),
                hop ? registry.hop(WF, plan.references()) : null), result);
        return result.rows().get(0)[0];
    }

    @Test
    @DisplayName("추출 문장이 이어 붙인 조합 코드를 조립 문장이 그대로 고르면 코드명이 붙는다")
    void concatenatedInExtraction() {
        combined("BR.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD");
        extract("acct_1", "계좌", "SELECT b.BR_CD || a.L_CD || a.M_CD || p.S_CD AS 상품, a.BAL AS 잔액 "
                + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID");

        assertThat(assembleFirstCell("SELECT x.상품 FROM acct_1 x", "1020A001")).isEqualTo("정기예금 1년");
    }

    @Test
    @DisplayName("다른 적재에서 온 조각을 조립 문장이 이어 붙여도 계보로 물리 컬럼을 되짚어 코드명이 붙는다")
    void concatenatedAcrossLoadsInAssembly() {
        combined("ACCT.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD");
        extract("acct_1", "계좌", "SELECT a.BR_CD, a.L_CD, a.M_CD, a.PRD_ID FROM ACCT a");
        extract("prd_1", "상품", "SELECT p.PRD_ID, p.S_CD FROM PRD p");

        Object cell = assembleFirstCell("SELECT x.BR_CD || x.L_CD || x.M_CD || y.S_CD AS 상품 "
                + "FROM acct_1 x JOIN prd_1 y ON x.PRD_ID = y.PRD_ID", "1020A001");

        assertThat(cell).isEqualTo("정기예금 1년");
    }

    @Test
    @DisplayName("부점코드를 부점 테이블과 같다고 건 근거가 추출 문장의 ON 에 있으면 그것으로 잇는다")
    void extractionEqualityCarriesOver() {
        combined("BR.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD");
        extract("acct_1", "계좌", "SELECT a.BR_CD, a.L_CD, a.M_CD, a.PRD_ID, b.BR_NM "
                + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD");
        extract("prd_1", "상품", "SELECT p.PRD_ID, p.S_CD FROM PRD p");

        Object cell = assembleFirstCell("SELECT x.BR_CD || x.L_CD || x.M_CD || y.S_CD AS 상품 "
                + "FROM acct_1 x JOIN prd_1 y ON x.PRD_ID = y.PRD_ID", "1020A001");

        assertThat(cell).isEqualTo("정기예금 1년");
    }

    @Test
    @DisplayName("조립 문장이 읽지 않은 적재의 추출 문장이 건 같은 값 근거는 조합 코드의 근거가 되지 않는다")
    void equalityOfUnreadLoadIsNotEvidence() {
        combined("BR.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD");
        extract("acct_1", "계좌", "SELECT a.BR_CD, a.L_CD, a.M_CD, a.PRD_ID FROM ACCT a");
        extract("acct_2", "계좌", "SELECT a.BR_CD, b.BR_NM FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD");
        extract("prd_1", "상품", "SELECT p.PRD_ID, p.S_CD FROM PRD p");

        Object cell = assembleFirstCell("SELECT x.BR_CD || x.L_CD || x.M_CD || y.S_CD AS 상품 "
                + "FROM acct_1 x JOIN prd_1 y ON x.PRD_ID = y.PRD_ID", "1020A001");

        assertThat(cell).isEqualTo("1020A001");
    }

    @Test
    @DisplayName("조각 하나라도 계보가 없으면(집계 등) 코드 그대로다")
    void partWithoutLineageStaysCode() {
        combined("ACCT.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD");
        extract("acct_1", "계좌", "SELECT a.BR_CD, a.L_CD, MAX(a.M_CD) AS M_CD, a.PRD_ID FROM ACCT a "
                + "GROUP BY a.BR_CD, a.L_CD, a.PRD_ID");
        extract("prd_1", "상품", "SELECT p.PRD_ID, p.S_CD FROM PRD p");

        Object cell = assembleFirstCell("SELECT x.BR_CD || x.L_CD || x.M_CD || y.S_CD AS 상품 "
                + "FROM acct_1 x JOIN prd_1 y ON x.PRD_ID = y.PRD_ID", "1020A001");

        assertThat(cell).isEqualTo("1020A001");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "RIGHT('00' || a.L_CD, 2)",
            "CAST(RIGHT('00' || a.L_CD, 2) AS VARCHAR)",
            "COALESCE(a.L_CD, '00')"})
    @DisplayName("추출 문장이 값을 바꿔 실은 컬럼을 조립 문장이 이어 붙이면 코드 그대로다")
    void partChangedInExtractionStaysCode(String changed) {
        combined("ACCT.L_CD,ACCT.M_CD");
        extract("acct_1", "계좌", "SELECT " + changed + " AS L_CD, a.M_CD FROM ACCT a");

        assertThat(assembleFirstCell("SELECT x.L_CD || x.M_CD AS 상품 FROM acct_1 x", "1020A001")).isEqualTo("1020A001");
        assertThat(assembleFirstCell("SELECT q.L_CD || q.M_CD AS 상품 FROM (SELECT * FROM acct_1) q", "1020A001"))
                .isEqualTo("1020A001");
    }

    @Test
    @DisplayName("추출 문장이 캐스트만 했거나 빈 문자열만 붙인 컬럼은 그 컬럼의 조각이다")
    void plainCastInExtractionIsLabeled() {
        combined("ACCT.L_CD,ACCT.M_CD");
        extract("acct_1", "계좌", "SELECT CAST(a.L_CD AS VARCHAR) AS L_CD, CONCAT(a.M_CD, '') AS M_CD FROM ACCT a");

        assertThat(assembleFirstCell("SELECT x.L_CD || x.M_CD AS 상품 FROM acct_1 x", "1020A001")).isEqualTo("정기예금 1년");
    }

    @ParameterizedTest
    @ValueSource(strings = {"RIGHT('00' || x.L_CD, 2)", "MAX(x.L_CD)"})
    @DisplayName("조립 문장의 파생 테이블이 값을 바꾼 조각은 적재 컬럼과 이름이 같아도 코드 그대로다")
    void partChangedInAssemblyDerivedTableStaysCode(String changed) {
        combined("ACCT.L_CD,ACCT.M_CD");
        extract("acct_1", "계좌", "SELECT a.L_CD, a.M_CD FROM ACCT a");

        assertThat(assembleFirstCell("SELECT q.L_CD || q.M_CD AS 상품 FROM (SELECT " + changed
                + " AS L_CD, x.M_CD FROM acct_1 x GROUP BY x.L_CD, x.M_CD) q", "1020A001")).isEqualTo("1020A001");
    }

    @Test
    @DisplayName("계보 없는 조각이 낀 이어 붙인 결과는 Column Hint 와 같은 이름이어도 그 사전을 쓰지 않는다")
    void concatenationWithoutLineageIsNotLabeledByName() {
        combined("ACCT.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD");
        extract("acct_1", "계좌", "SELECT a.BR_CD, MAX(a.L_CD) AS L_CD, a.PRD_ID FROM ACCT a "
                + "GROUP BY a.BR_CD, a.PRD_ID");

        Object cell = assembleFirstCell("SELECT x.BR_CD || x.L_CD AS STAT_CD FROM acct_1 x", "01", true);

        assertThat(cell).isEqualTo("01");
    }

    @Test
    @DisplayName("같은 이름의 적재 컬럼이 출처를 달리해 여럿이어도 조립 문장이 고른 적재표의 계보를 따른다")
    void sameLoadedColumnNameIsResolvedByItsLoad() {
        when(codeMappingService.loadCombinedByVersion(VERSION)).thenReturn(List.of());
        extract("ord_1", "주문", "SELECT o.STAT_CD AS 상태, o.ORD_ID FROM ORD o");
        extract("dlv_1", "배송", "SELECT d.DLV_STAT AS 상태, d.ORD_ID FROM DLV d");

        Object cell = assembleFirstCell("SELECT x.상태 FROM ord_1 x JOIN dlv_1 y ON x.ORD_ID = y.ORD_ID", "01");

        assertThat(cell).isEqualTo("정상");
    }

    @Test
    @DisplayName("조립 문장이 고른 적재표에 그 컬럼의 계보가 없으면 다른 적재의 같은 이름 계보를 빌리지 않는다")
    void pinnedLoadWithoutLineageDoesNotBorrowAnotherLoads() {
        when(codeMappingService.loadCombinedByVersion(VERSION)).thenReturn(List.of());
        extract("ord_1", "주문", "SELECT CASE WHEN o.AMT > 0 THEN '01' ELSE '02' END AS 상태, o.ORD_ID FROM ORD o");
        extract("dlv_1", "배송", "SELECT d.STAT_CD AS 상태, d.ORD_ID FROM DLV d");

        Object cell = assembleFirstCell("SELECT x.상태 FROM ord_1 x JOIN dlv_1 y ON x.ORD_ID = y.ORD_ID", "01", true);

        assertThat(cell).isEqualTo("01");
    }

    @Test
    @DisplayName("조립 문장이 고른 적재표의 계보로 옮긴 물리 컬럼은 다른 적재의 같은 이름 적재 컬럼 계보를 다시 타지 않는다")
    void physicalColumnDoesNotHopThroughAnotherLoadsColumnOfTheSameName() {
        when(codeMappingService.loadCombinedByVersion(VERSION)).thenReturn(List.of());
        extract("ord_1", "주문", "SELECT o.STATUS AS 상태, o.ORD_ID FROM ORD o");
        extract("dlv_1", "배송", "SELECT d.STAT_CD AS STATUS, d.ORD_ID FROM DLV d");

        Object cell = assembleFirstCell("SELECT x.상태 FROM ord_1 x JOIN dlv_1 y ON x.ORD_ID = y.ORD_ID", "01", true);

        assertThat(cell).isEqualTo("01");
    }

    @Test
    @DisplayName("조립 문장이 고른 적재표에 계보가 없으면 적재 컬럼 이름이 Column Hint 와 같아도 이름으로 라벨을 달지 않는다")
    void pinnedLoadWithoutLineageIsNotLabeledByName() {
        when(codeMappingService.loadCombinedByVersion(VERSION)).thenReturn(List.of());
        extract("ord_1", "주문", "SELECT CASE WHEN o.AMT > 0 THEN '01' ELSE '02' END AS STAT_CD, o.ORD_ID FROM ORD o");

        assertThat(assembleFirstCell("SELECT x.STAT_CD FROM ord_1 x", "01", true)).isEqualTo("01");
    }

    @Test
    @DisplayName("소속을 고르지 않은 컬럼의 적재 컬럼에 계보가 없으면 그 이름이 Column Hint 와 같아도 이름으로 라벨을 달지 않는다")
    void unpinnedColumnWithoutLineageIsNotLabeledByName() {
        when(codeMappingService.loadCombinedByVersion(VERSION)).thenReturn(List.of());
        extract("ord_1", "주문", "SELECT CASE WHEN o.AMT > 0 THEN '01' ELSE '02' END AS STAT_CD, o.ORD_ID FROM ORD o");
        extract("dlv_1", "배송", "SELECT d.DLV_ID, d.ORD_ID AS DLV_ORD_ID FROM DLV d");

        Object cell = assembleFirstCell("SELECT STAT_CD FROM ord_1 x JOIN dlv_1 y ON x.ORD_ID = y.DLV_ORD_ID", "01",
                true);

        assertThat(cell).isEqualTo("01");
    }

    @Test
    @DisplayName("소속을 고르지 않은 컬럼을 적재 둘이 다른 출처로 들면 그 이름이 Column Hint 와 같아도 라벨을 달지 않는다")
    void unpinnedColumnOfTwoOriginsIsNotLabeledByName() {
        when(codeMappingService.loadCombinedByVersion(VERSION)).thenReturn(List.of());
        extract("ord_1", "주문", "SELECT o.ORD_STAT AS STAT_CD, o.ORD_ID FROM ORD o");
        extract("dlv_1", "배송", "SELECT d.DLV_STAT AS STAT_CD, d.ORD_ID FROM DLV d");

        Object cell = assembleFirstCell("SELECT STAT_CD FROM ord_1 x JOIN dlv_1 y ON x.ORD_ID = y.ORD_ID", "01", true);

        assertThat(cell).isEqualTo("01");
    }

    @Test
    @DisplayName("집합연산이 없는 추출은 실행 core 를 지나도 적재 컬럼에 코드명이 붙는다")
    void extractionWithoutSetOperationIsLabeled() {
        runExtraction("ord_1", "주문", "SELECT STAT_CD AS CD FROM ORD", "CD");

        assertThat(assembleFirstCell("SELECT x.CD FROM ord_1 x", "01", true)).isEqualTo("정상");
    }

    @Test
    @DisplayName("집합연산이 든 추출의 적재 컬럼은 첫 갈래의 사전으로 라벨을 달지 않는다")
    void setOperationInExtractionIsNotLabeled() {
        runExtraction("ord_1", "주문", "SELECT STAT_CD AS CD FROM ORD UNION ALL SELECT RET_STAT FROM RET", "CD");
        extract("dlv_1", "배송", "SELECT d.ORD_ID, d.STAT_CD AS CD FROM DLV d");

        assertThat(assembleFirstCell("SELECT x.CD FROM ord_1 x JOIN dlv_1 y ON x.CD = y.CD", "01", true))
                .isEqualTo("01");
    }

    @Test
    @DisplayName("집합연산이 든 추출을 조립 문장이 SELECT * 로 골라도 이름이 같은 사전을 빌리지 않는다")
    void setOperationInExtractionIsNotLabeledByNameThroughStar() {
        runExtraction("ord_1", "주문", "SELECT STAT_CD FROM ORD UNION ALL SELECT RET_STAT FROM RET", "STAT_CD");
        extract("dlv_1", "배송", "SELECT d.STAT_CD FROM DLV d");

        assertThat(assembleCell("SELECT * FROM ord_1", "STAT_CD", "01", true)).isEqualTo("01");
    }

    @Test
    @DisplayName("집합연산이 든 추출이 이어 붙인 컬럼은 첫 갈래의 조각으로 조합 코드 라벨을 달지 않는다")
    void concatenationInSetOperationExtractionIsNotLabeled() {
        combined("ACCT.L_CD,ACCT.M_CD");
        runExtraction("acct_1", "계좌", "SELECT a.L_CD || a.M_CD AS CD FROM ACCT a "
                + "UNION ALL SELECT o.X_CD || o.Y_CD FROM OLD_ACCT o", "CD");

        assertThat(assembleFirstCell("SELECT x.CD FROM acct_1 x", "1020A001", true)).isEqualTo("1020A001");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT COUNT(DISTINCT s.STAT_CD) AS STAT_CD FROM ord_1 s",
            "SELECT COUNT(*) AS STAT_CD FROM ord_1 s",
            "SELECT COALESCE(COUNT(*), 0) AS STAT_CD FROM ord_1 s",
            "SELECT ROW_NUMBER() OVER (ORDER BY s.ORD_ID) AS STAT_CD FROM ord_1 s",
            "SELECT CASE s.STAT_CD WHEN '01' THEN '02' ELSE '01' END AS STAT_CD FROM ord_1 s",
            "SELECT CASE s.STAT_CD WHEN '01' THEN '02' ELSE '01' END AS GRP FROM ord_1 s",
            "SELECT CASE WHEN s.ORD_ID > 0 THEN '01' ELSE '02' END AS STAT_CD FROM ord_1 s",
            "SELECT c.STAT_CD FROM (SELECT COUNT(*) AS STAT_CD FROM ord_1) c",
            "WITH c AS (SELECT COUNT(*) AS STAT_CD FROM ord_1) SELECT * FROM c",
            "SELECT (SELECT COUNT(*) FROM ord_1) AS STAT_CD"})
    @DisplayName("조립 문장이 집계·윈도우·CASE 로 만든 값에는 헤더 이름이 코드 컬럼과 같아도 라벨을 달지 않는다")
    void valueComputedInAssemblyIsNotLabeled(String assemblySql) {
        extract("ord_1", "주문", "SELECT o.STAT_CD, o.ORD_ID FROM ORD o");
        String header = assemblySql.contains("GRP") ? "GRP" : "STAT_CD";

        assertThat(assembleCell(assemblySql, header, "01", true)).isEqualTo("01");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT CASE WHEN x.ORD_ID > 0 THEN x.상태 ELSE '99' END AS 결과 FROM ord_1 x JOIN dlv_1 y ON x.ORD_ID = y.ORD_ID",
            "SELECT COALESCE(x.상태, '99') AS 결과 FROM ord_1 x JOIN dlv_1 y ON x.ORD_ID = y.ORD_ID",
            "SELECT (SELECT s.상태 FROM ord_1 s LIMIT 1) AS STAT_CD"})
    @DisplayName("조립 문장의 식이라도 코드값이 그대로 지나가면 고른 적재표의 계보나 이름으로 라벨을 단다")
    void codePassingThroughAssemblyIsLabeled(String assemblySql) {
        extract("ord_1", "주문", "SELECT o.STAT_CD AS 상태, o.ORD_ID FROM ORD o");
        extract("dlv_1", "배송", "SELECT d.DLV_STAT AS 상태, d.ORD_ID FROM DLV d");
        String header = assemblySql.contains("결과") ? "결과" : "STAT_CD";

        assertThat(assembleCell(assemblySql, header, "01", true)).isEqualTo("정상");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT * FROM ord_1",
            "SELECT x.* FROM ord_1 x",
            "SELECT q.STAT_CD FROM (SELECT * FROM ord_1) q JOIN dlv_1 y ON q.ORD_ID = y.ORD_ID",
            "SELECT * FROM ord_1 x JOIN dlv_1 y ON x.ORD_ID = y.ORD_ID"})
    @DisplayName("SELECT * 로 읽은 적재 컬럼에 계보가 없으면 다른 적재의 같은 이름 계보도 사전 이름도 빌리지 않는다")
    void starColumnWithoutLineageBorrowsNothing(String assemblySql) {
        runExtraction("ord_1", "주문", "SELECT CASE WHEN o.AMT > 0 THEN '01' ELSE '02' END AS STAT_CD, o.ORD_ID FROM ORD o",
                "STAT_CD", "ORD_ID");
        runExtraction("dlv_1", "배송", "SELECT d.STAT_CD, d.ORD_ID FROM DLV d", "STAT_CD", "ORD_ID");

        assertThat(assembleCell(assemblySql, "STAT_CD", "01", true)).isEqualTo("01");
    }

    @Test
    @DisplayName("SELECT * 는 읽는 적재의 계보만 따른다 — 같은 이름을 다른 출처로 든 적재가 남아 있어도 갈린다")
    void starFollowsTheLoadItReads() {
        runExtraction("ord_1", "주문", "SELECT o.STAT_CD AS 상태 FROM ORD o", "상태");
        runExtraction("dlv_1", "배송", "SELECT d.DLV_STAT AS 상태 FROM DLV d", "상태");
        runExtraction("ret_1", "반품", "SELECT r.RET_STAT AS STAT_CD FROM RET r", "STAT_CD");

        assertThat(assembleCell("SELECT * FROM ord_1", "상태", "01", true)).isEqualTo("정상");
        assertThat(assembleCell("SELECT * FROM dlv_1", "상태", "01", true)).isEqualTo("01");
        assertThat(assembleCell("SELECT * FROM ret_1", "STAT_CD", "01", true)).isEqualTo("01");
        assertThat(assembleCell("SELECT * FROM ord_1 x JOIN dlv_1 y ON x.상태 = y.상태", "상태", "01", true)).isEqualTo("01");
    }

    @Test
    @DisplayName("SELECT * 로 읽은 적재 컬럼이 추출에서 이어 붙인 조합 코드면 이름을 적은 것과 같이 코드명이 붙는다")
    void concatenatedColumnThroughStarIsLabeled() {
        combined("ACCT.L_CD,ACCT.M_CD");
        runExtraction("acct_1", "계좌", "SELECT a.L_CD || a.M_CD AS 상품 FROM ACCT a", "상품");

        assertThat(assembleCell("SELECT * FROM acct_1", "상품", "1020A001", true)).isEqualTo("정기예금 1년");
    }

    @Test
    @DisplayName("* REPLACE 로 바꾼 값에는 라벨을 달지 않고, * RENAME 으로 이름만 바꾼 컬럼은 계보를 지킨다")
    void starReplaceAndRename() {
        runExtraction("ord_1", "주문", "SELECT o.STAT_CD, o.AMT FROM ORD o", "STAT_CD", "AMT");

        assertThat(assembleCell("SELECT * REPLACE (CASE WHEN AMT > 0 THEN '01' ELSE '02' END AS STAT_CD) FROM ord_1",
                "STAT_CD", "01", true)).isEqualTo("01");
        assertThat(assembleCell("SELECT * REPLACE (ROUND(AMT) AS AMT) FROM ord_1", "STAT_CD", "01", true))
                .isEqualTo("정상");
        assertThat(assembleCell("SELECT * RENAME (STAT_CD AS 상태) FROM ord_1", "상태", "01", true)).isEqualTo("정상");
    }
}
