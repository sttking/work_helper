package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — {@code ExpressionExprAnalyzer} 가 식 조각을 감싸는 네 형태
 * 각각에 대해 분석기가 {@code references.tables}/{@code columns} 로 무엇을 돌려주는가.
 * 카탈로그 대조 규칙이 이 응답 모양에 100% 의존하므로, 분석기를 실물로 물려 검증한다.
 *
 * Rule: SL-C2, SL-I20
 */
class ExpressionExprAnalyzerAnalysisTest {

    private static final String DUMMY = JoinExprAnalyzer.WRAPPER_DUMMY_TABLE; // x_dummy_t

    private SqlAnalysisService client;

    /** manifest 없이 원문만 읽는 분석기 — 카탈로그 대조 경로가 쓰는 것과 같은 설정이다. */
    private static SqlAnalysisService analyzer() {
        return new SqlAnalysisService(null, "postgres");
    }

    @BeforeEach
    void setUp() {
        client = analyzer();
    }

    @Test
    @DisplayName("(c) unqualified projection fragment → tables 비고, 컬럼은 table=null 로 추출 (규칙2 전제)")
    void wrapBranchC_unqualifiedFragment_yieldsNullTableColumn() {
        // ExpressionExprAnalyzer.wrap (c): "SELECT " + expr + " FROM " + dummy
        ExprReferences refs = analyze("SELECT SUM(curr_cd) FROM " + DUMMY);

        assertThat(refs.tables()).isEmpty(); // dummy 는 ExprReferences.from 에서 제거됨
        assertThat(refs.columns()).contains(new ColumnRef(null, "curr_cd"));
    }

    @Test
    @DisplayName("(a) FROM 있는 full SELECT → tables 에 물리 테이블 (dummy 아님) — tables-only 경로 전제")
    void wrapBranchA_fullSelectWithFrom_yieldsTable() {
        // ExpressionExprAnalyzer.wrap (a): FROM 있는 SELECT 는 그대로. SELECT COUNT(*) → 컬럼 없음.
        ExprReferences refs = analyze("SELECT COUNT(*) FROM aicfo_cash");

        assertThat(refs.tables()).contains("aicfo_cash");
        assertThat(refs.tables()).doesNotContain(DUMMY);
    }

    @Test
    @DisplayName("(c) qualified 컬럼 fragment → columns 에 (qualifier, col), tables 비고 — 규칙2 qualified drop 전제")
    void wrapBranchC_qualifiedFragment_preservesQualifier() {
        // ExpressionExprAnalyzer.wrap (c). qualifier(aicfo_acct)는 FROM source 가 아니라 컬럼 qualifier 로만 등장.
        ExprReferences refs = analyze("SELECT SUM(aicfo_acct.cntrct_amt) FROM " + DUMMY);

        assertThat(refs.tables()).isEmpty(); // FROM 은 dummy 뿐 → 제거
        assertThat(refs.columns()).contains(new ColumnRef("aicfo_acct", "cntrct_amt"));
    }

    @Test
    @DisplayName("(b) FROM 없는 projection-list → dummy 부착 후 모든 projection 컬럼 추출 (누락 방지 분기)")
    void wrapBranchB_projectionListWithoutFrom_extractsAllColumns() {
        // ExpressionExprAnalyzer.wrap (b): SELECT(FROM 없음) → expr + " FROM " + dummy
        ExprReferences refs = analyze("SELECT bal_amt, curr_cd FROM " + DUMMY);

        assertThat(refs.tables()).isEmpty();
        assertThat(columnNames(refs)).contains("bal_amt", "curr_cd");
    }

    @Test
    @DisplayName("(a) 상관 서브쿼리 outer-alias → ancestor scope 로 실테이블명 resolve, raw alias 미방출")
    void correlatedSubquery_outerAliasResolvedToRealTable() {
        // 2026-07-22 회귀: 서브쿼리 안 `a.pay_no` 의 qualifier 가 현재 scope 에서만 resolve 되다
        // 실패해 raw alias 'a' 가 table 로 방출 → SlValidationService 가 unknown model ERROR.
        ExprReferences refs = analyze(
                "SELECT a.pay_no, "
                        + "(SELECT COUNT(*) FROM pay_detail s WHERE s.pay_no = a.pay_no) AS c "
                        + "FROM pay_master a");

        assertThat(refs.tables()).contains("pay_master", "pay_detail");
        assertThat(refs.columns()).contains(
                new ColumnRef("pay_master", "pay_no"), new ColumnRef("pay_detail", "pay_no"));
        assertThat(refs.columns()).noneMatch(c -> "a".equals(c.table()));
    }

    @Test
    @DisplayName("(c+manifest) fragment 의 free alias (소비 쿼리 alias) → model 미매칭이면 table=null 로 downgrade")
    void freeAliasFragment_withManifest_downgradedToNullTable() {
        SemanticLayerLoader manifestLoader = new SemanticLayerLoader("it-test", null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return Map.of(
                        "semantic_tables", List.of(Map.of(
                                "name", "pay_detail",
                                "node_relation", Map.of("alias", "pay_detail"),
                                "columns", List.of(Map.of("name", "pay_no", "column", "pay_no")))),
                        "expressions", List.of());
            }
        };
        SqlAnalysisService manifestClient =
                new SqlAnalysisService(manifestLoader, "postgres");

        // ExpressionExprAnalyzer.wrap (c) 형태 — `b` 는 fragment 를 소비하는 바깥 쿼리의 alias.
        SqlAnalysisService.AnalyzeSqlResult result = manifestClient.analyze(
                "SELECT SUM((SELECT COUNT(*) FROM pay_detail WHERE pay_detail.pay_no = b.pay_no)) AS c FROM "
                        + DUMMY, false);
        assertThat(result.isValid()).isTrue();
        ExprReferences refs = ExprReferences.from(result);

        assertThat(refs.columns()).contains(
                new ColumnRef("pay_detail", "pay_no"), new ColumnRef(null, "pay_no"));
        assertThat(refs.columns()).noneMatch(c -> "b".equals(c.table()));
    }

    /** wrapped SQL 을 분석해 resolver 가 실제 소비하는 contract 표면({@link ExprReferences})으로 변환. */
    private ExprReferences analyze(String wrappedSql) {
        SqlAnalysisService.AnalyzeSqlResult result = client.analyze(wrappedSql, false);
        assertThat(result.isValid()).isTrue();
        return ExprReferences.from(result);
    }

    private static List<String> columnNames(ExprReferences refs) {
        List<String> out = new ArrayList<>();
        for (ColumnRef c : refs.columns()) out.add(c.column());
        return out;
    }
}
