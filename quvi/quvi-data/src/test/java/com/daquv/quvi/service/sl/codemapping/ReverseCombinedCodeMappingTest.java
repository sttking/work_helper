package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier.Evidence;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.ColumnEquality;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.SourceColumn;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 여러 컬럼을 이어 붙인 결과 컬럼은 등록된 조합 컬럼과 순서대로 같을 때만 코드명으로 바뀐다.
 * 테이블이 달라도 SQL 의 ON·WHERE 나 SL join 이 같다고 건 컬럼이면 같은 조각이다. 근거가 없거나 맞는 mapping 이
 * 둘이면 코드를 그대로 둔다. 조합 mapping 의 사전은 컬럼 하나짜리 결과에 쓰지 않는다.
 *
 * <p>SQL 은 실제 분석기로 읽는다 — 손으로 넣은 trace 로는 분석기와 역매핑 사이의 계약이 잠기지 않는다.
 *
 * Rule: CM-C15, CM-I15
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("조합 코드 역매핑")
class ReverseCombinedCodeMappingTest {

    private static final String USER_ID = "user-001";
    private static final Long VERSION_ID = 100L;
    private static final String PRODUCT = "PRODUCT_CODE";
    private static final String JOINED = "SELECT b.BR_CD || a.L_CD || a.M_CD || p.S_CD AS 상품 "
            + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID";

    @Mock
    private CodeMappingService codeMappingService;

    @Mock
    private JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;

    private ReverseCodeMappingApplier applier;

    @BeforeEach
    void setUp() {
        applier = new ReverseCodeMappingApplier(new CodeMappingLoader(codeMappingService), joinAdjacencyIndexLoader);
        Map<String, String> products = new LinkedHashMap<>();
        products.put("1020A001", "정기예금 1년");
        products.put("2050B001", "주택담보대출");
        // 소분류 코드가 우연히 조합 사전의 키와 같다 — 컬럼 하나짜리 결과에 이 사전을 쓰면 틀린 이름이 붙는다.
        products.put("001", "엉뚱한 이름");
        Map<String, Map<String, String>> reverse = new LinkedHashMap<>();
        reverse.put(PRODUCT, products);
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID)).thenReturn(reverse);
        when(codeMappingService.loadCombinedByVersion(VERSION_ID)).thenReturn(List.of(
                combined(PRODUCT, "BR.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD")));
    }

    private static CodeMappingService.CombinedMapping combined(String key, String columns) {
        return new CodeMappingService.CombinedMapping(key, CombinedColumns.parse(columns));
    }

    private Object relabel(String sql, String dialect, Object cell) {
        SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(sql, dialect, null, false);
        SelectAliasTrace.Concatenations concatenations = new SelectAliasTrace.Concatenations(
                analysis.selectConcatenations(), analysis.columnEqualities());
        String header = analysis.selectAliasTrace().keySet().stream().findFirst()
                .orElseGet(() -> analysis.selectConcatenations().keySet().iterator().next());
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{cell});
        SqlResult result = new SqlResult(List.of(new ColumnHeader(header, ColumnType.VARCHAR)), rows);
        applier.apply(USER_ID, VERSION_ID, new Evidence(analysis.selectAliasTrace(), concatenations, null), result);
        return result.rows().get(0)[0];
    }

    @Test
    @DisplayName("흩어진 테이블의 컬럼을 등록된 순서로 이어 붙이면 코드명으로 바뀐다")
    void registeredOrderAcrossJoinsGetsTheName() {
        assertThat(relabel(JOINED, "postgres", "1020A001")).isEqualTo("정기예금 1년");
    }

    @Test
    @DisplayName("순서가 다르면 코드 그대로다")
    void differentOrderStaysCode() {
        String swapped = "SELECT a.L_CD || b.BR_CD || a.M_CD || p.S_CD AS 상품 "
                + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID";

        assertThat(relabel(swapped, "postgres", "1020A001")).isEqualTo("1020A001");
    }

    @Test
    @DisplayName("계좌의 부점코드를 써도 ON 이 부점 테이블과 같다고 걸었으면 같은 조각이다")
    void onEqualityStandsInForTheRegisteredTable() {
        String viaAccount = "SELECT a.BR_CD || a.L_CD || a.M_CD || p.S_CD AS 상품 "
                + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID";

        assertThat(relabel(viaAccount, "postgres", "1020A001")).isEqualTo("정기예금 1년");
    }

    @Test
    @DisplayName("부점 테이블을 JOIN 하지 않아도 SL join 이 같다고 건 컬럼이면 같은 조각이다")
    void slJoinStandsInWhenTheSqlDoesNotJoin() {
        String noBranchJoin = "SELECT a.BR_CD || a.L_CD || a.M_CD || p.S_CD AS 상품 "
                + "FROM ACCT a JOIN PRD p ON a.PRD_ID = p.PRD_ID";

        assertThat(relabel(noBranchJoin, "postgres", "1020A001")).isEqualTo("1020A001");

        when(joinAdjacencyIndexLoader.columnEqualities(VERSION_ID)).thenReturn(List.of(new ColumnEquality(
                new SourceColumn("ACCT", "BR_CD"), new SourceColumn("BR", "BR_CD"))));
        assertThat(relabel(noBranchJoin, "postgres", "1020A001")).isEqualTo("정기예금 1년");
    }

    @Test
    @DisplayName("SQL Server 의 + 와 CONCAT 도 같은 판정이다")
    void plusAndConcatAreTheSame() {
        String plus = "SELECT b.BR_CD + a.L_CD + a.M_CD + p.S_CD AS 상품 "
                + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID";
        String concat = "SELECT CONCAT(b.BR_CD, a.L_CD, a.M_CD, p.S_CD) AS 상품 "
                + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID";

        assertThat(relabel(plus, "tsql", "2050B001")).isEqualTo("주택담보대출");
        assertThat(relabel(concat, "postgres", "2050B001")).isEqualTo("주택담보대출");
    }

    @Test
    @DisplayName("조합 mapping 의 사전은 컬럼 하나짜리 결과에 쓰지 않는다")
    void combinedDictionaryIsNotUsedForASingleColumn() {
        Map<String, Map<String, String>> reverse = new LinkedHashMap<>();
        reverse.put("S_CD", new LinkedHashMap<>(Map.of("001", "엉뚱한 이름")));
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID)).thenReturn(reverse);
        when(codeMappingService.loadCombinedByVersion(VERSION_ID)).thenReturn(List.of(
                combined("S_CD", "BR.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD")));

        assertThat(relabel("SELECT p.S_CD FROM PRD p", "postgres", "001")).isEqualTo("001");
    }

    @Test
    @DisplayName("이어 붙인 결과를 컬럼 하나짜리 mapping 의 이름으로 불러도 그 사전을 쓰지 않고 조합으로만 판정한다")
    void concatenationNamedAfterASingleMappingIsJudgedOnlyAsCombined() {
        Map<String, Map<String, String>> reverse = new LinkedHashMap<>();
        reverse.put(PRODUCT, new LinkedHashMap<>(Map.of("1020A001", "정기예금 1년")));
        // 조각 컬럼의 단일 사전에 이어 붙인 값과 우연히 같은 코드가 있다.
        reverse.put("S_CD", new LinkedHashMap<>(Map.of("1020A001", "소분류 오답")));
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID)).thenReturn(reverse);
        String named = "SELECT b.BR_CD || a.L_CD || a.M_CD || p.S_CD AS S_CD "
                + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID";
        String swapped = "SELECT a.L_CD || b.BR_CD || a.M_CD || p.S_CD AS S_CD "
                + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID";

        assertThat(relabel(named, "postgres", "1020A001")).isEqualTo("정기예금 1년");
        assertThat(relabel(swapped, "postgres", "1020A001")).isEqualTo("1020A001");

        when(codeMappingService.loadCombinedByVersion(VERSION_ID)).thenReturn(List.of());
        assertThat(relabel(named, "postgres", "1020A001")).isEqualTo("1020A001");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT CAST(RIGHT('00' + a.L_CD, 2) AS VARCHAR(2)) + a.M_CD AS S_CD FROM ACCT a",
            "SELECT CAST(CASE a.L_CD WHEN '1' THEN '2' ELSE '1' END AS VARCHAR(2)) + a.M_CD AS S_CD FROM ACCT a",
            "SELECT q.L_CD + q.M_CD AS S_CD FROM (SELECT RIGHT('00' + a.L_CD, 2) AS L_CD, a.M_CD FROM ACCT a) q",
            "SELECT q.CD AS S_CD FROM (SELECT CAST(RIGHT('00' + a.L_CD, 2) AS VARCHAR(2)) + a.M_CD AS CD FROM ACCT a) q",
            "WITH q AS (SELECT RIGHT('00' + a.L_CD, 2) AS L_CD, a.M_CD FROM ACCT a) SELECT q.L_CD + q.M_CD AS S_CD FROM q"})
    @DisplayName("값을 바꾼 조각이 캐스트·파생 테이블·CTE 안에 있어도 코드 그대로고, 헤더 이름의 단일 사전도 쓰지 않는다")
    void changedPieceStaysCodeWhereverItChanged(String sql) {
        registerTwoPieces();

        assertThat(relabel(sql, "tsql", "1020A001")).isEqualTo("1020A001");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT CAST(a.L_CD AS VARCHAR(2)) + a.M_CD AS S_CD FROM ACCT a",
            "SELECT q.L_CD + q.M_CD AS S_CD FROM (SELECT CAST(a.L_CD AS VARCHAR(2)) AS L_CD, a.M_CD + '' AS M_CD FROM ACCT a) q",
            "WITH q AS (SELECT a.L_CD, a.M_CD FROM ACCT a) SELECT q.L_CD + q.M_CD AS S_CD FROM q"})
    @DisplayName("캐스트만 하거나 빈 문자열만 붙인 컬럼은 파생 테이블·CTE 를 지나도 그 컬럼의 조각이다")
    void unchangedPieceIsLabeled(String sql) {
        registerTwoPieces();

        assertThat(relabel(sql, "tsql", "1020A001")).isEqualTo("정기예금 1년");
    }

    private void registerTwoPieces() {
        Map<String, Map<String, String>> reverse = new LinkedHashMap<>();
        reverse.put(PRODUCT, new LinkedHashMap<>(Map.of("1020A001", "정기예금 1년")));
        reverse.put("S_CD", new LinkedHashMap<>(Map.of("1020A001", "소분류 오답")));
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID)).thenReturn(reverse);
        when(codeMappingService.loadCombinedByVersion(VERSION_ID)).thenReturn(List.of(
                combined(PRODUCT, "ACCT.L_CD,ACCT.M_CD")));
    }

    @Test
    @DisplayName("같은 조각으로 등록된 mapping 이 둘이면 어느 것도 고르지 않는다")
    void twoMatchingMappingsLeaveTheCode() {
        when(codeMappingService.loadCombinedByVersion(VERSION_ID)).thenReturn(List.of(
                combined(PRODUCT, "BR.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD"),
                combined("PRODUCT_CODE_OLD", "BR.BR_CD,ACCT.L_CD,ACCT.M_CD,PRD.S_CD")));

        assertThat(relabel(JOINED, "postgres", "1020A001")).isEqualTo("1020A001");
    }
}
