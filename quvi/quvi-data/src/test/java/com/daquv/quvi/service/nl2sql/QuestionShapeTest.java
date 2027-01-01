package com.daquv.quvi.service.nl2sql;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.nl2sql.QuestionShape.Type;
import com.daquv.quvi.service.sql.analyze.ClauseBreakdown;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — 질의 유형과 질문 묶음 키는 Query Breakdown 다섯 칸과 쓴 Model 로만 정해진다. 별칭·table
 * 한정자·값·나열 순서·개수 제한의 크기가 달라도 같은 질문이고, 조건 column·분류 기준·쓴 Model 이 다르면 다른 질문이다.
 *
 * Rule: SLR-C35, SLR-C36
 */
class QuestionShapeTest {

    private static JsonNode json(String text) {
        try {
            return JsonMappers.DEFAULT.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode breakdownOf(String sql) {
        return breakdownOf(sql, "postgres");
    }

    private static JsonNode breakdownOf(String sql, String dialect) {
        Expression parsed = SqlAst.parseOne(sql, Dialect.of(dialect));
        return JsonMappers.DEFAULT.valueToTree(ClauseBreakdown.extract(sql, parsed, Dialect.of(dialect), FLAT));
    }

    private static final Map<String, Boolean> FLAT = Map.of("has_cte", false, "has_subquery", false,
            "has_union", false, "has_window_function", false);

    private static final String SUM_SALES = "{\"name\":\"total\",\"aggregated\":true,\"func\":\"SUM\",\"source_column\":\"amt\"}";

    @Test
    void 유형은_다섯_칸의_모양으로_정한다() {
        assertThat(QuestionShape.classify(json("{\"metrics\":[" + SUM_SALES + "],\"filters\":[],\"group_by\":[],"
                + "\"order_by\":[],\"limit\":null}"), FLAT)).isEqualTo(Type.SINGLE_VALUE);
        assertThat(QuestionShape.classify(json("{\"metrics\":[" + SUM_SALES + "],\"group_by\":[{\"column\":\"cust\"}],"
                + "\"order_by\":[]}"), FLAT)).isEqualTo(Type.GROUPED);
        assertThat(QuestionShape.classify(json("{\"metrics\":[" + SUM_SALES + "],\"group_by\":[{\"column\":\"cust\"}],"
                + "\"order_by\":[{\"column\":\"total\",\"direction\":\"DESC\"}],\"limit\":10}"), FLAT)).isEqualTo(Type.TOP_N);
        assertThat(QuestionShape.classify(json("{\"metrics\":[{\"name\":\"tx_id\",\"aggregated\":false}],"
                + "\"group_by\":[],\"order_by\":[]}"), FLAT)).isEqualTo(Type.LIST);
        assertThat(QuestionShape.classify(json("{\"metrics\":[" + SUM_SALES + "],\"partial\":true}"),
                Map.of("has_cte", true))).isEqualTo(Type.COMPOUND);
        assertThat(QuestionShape.classify(json("{\"metrics\":[{\"name\":\"r\",\"aggregated\":true,"
                + "\"window\":{\"func\":\"RANK\"}}]}"), FLAT)).isEqualTo(Type.COMPOUND);
        assertThat(QuestionShape.classify(null, null)).isEqualTo(Type.UNKNOWN);
    }

    /** 건너뛴 행(OFFSET)은 분해를 partial 로 만들지만 구조가 아니다 — "11–20위" 는 순위 질문이다. */
    @Test
    void 건너뛴_행은_복합이_아니라_순위다() {
        JsonNode ranks11to20 = json("{\"metrics\":[" + SUM_SALES + "],\"group_by\":[{\"column\":\"cust\"}],"
                + "\"order_by\":[{\"column\":\"total\",\"direction\":\"DESC\"}],\"limit\":10,\"partial\":true}");

        assertThat(QuestionShape.classify(ranks11to20, FLAT)).isEqualTo(Type.TOP_N);
    }

    /** 개수가 숫자 하나로 읽히지 않는 제한(비율·동률 포함·시작 행·그룹별·바인드 변수)도 개수 제한이다. */
    @Test
    void 숫자로_읽히지_않는_제한도_순위다() {
        String ranked = "SELECT cust, SUM(amt) AS total FROM sales GROUP BY cust ORDER BY total DESC ";
        assertThat(QuestionShape.classify(breakdownOf(ranked + "FETCH FIRST 10 PERCENT ROWS ONLY", "oracle"), FLAT))
                .isEqualTo(Type.TOP_N);
        assertThat(QuestionShape.classify(breakdownOf(ranked + "FETCH FIRST 10 ROWS WITH TIES", "oracle"), FLAT))
                .isEqualTo(Type.TOP_N);
        assertThat(QuestionShape.classify(breakdownOf(ranked + "LIMIT 5 BY cust", "clickhouse"), FLAT))
                .isEqualTo(Type.TOP_N);
        assertThat(QuestionShape.classify(breakdownOf(ranked + "LIMIT $1"), FLAT)).isEqualTo(Type.TOP_N);
        assertThat(QuestionShape.classify(breakdownOf(
                "SELECT TOP 10 PERCENT cust, SUM(amt) AS total FROM sales GROUP BY cust ORDER BY total DESC", "tsql"),
                FLAT)).isEqualTo(Type.TOP_N);
        assertThat(QuestionShape.classify(breakdownOf(ranked), FLAT)).isEqualTo(Type.GROUPED);
    }

    @Test
    void 별칭_한정자_값_순서_개수가_달라도_같은_질문이다() {
        JsonNode a = json("{\"metrics\":[{\"name\":\"total\",\"aggregated\":true,\"func\":\"SUM\",\"source_column\":\"amt\"}],"
                + "\"filters\":[{\"column\":\"BR_CD\",\"table\":\"t1\",\"op\":\"EQ\",\"literals\":[\"서울\"],\"clause\":\"where\"},"
                + "{\"column\":\"dt\",\"table\":\"t1\",\"op\":\"BETWEEN\",\"literals\":[\"2026-10-01\",\"2026-10-31\"],\"clause\":\"where\"}],"
                + "\"group_by\":[{\"column\":\"cust\",\"table\":\"t1\"}],"
                + "\"order_by\":[{\"column\":\"total\",\"from_select\":true,\"direction\":\"DESC\"}],\"limit\":10}");
        JsonNode b = json("{\"metrics\":[{\"name\":\"sales_sum\",\"aggregated\":true,\"func\":\"SUM\",\"source_column\":\"AMT\"}],"
                + "\"filters\":[{\"column\":\"dt\",\"table\":\"s\",\"op\":\"BETWEEN\",\"literals\":[\"2025-01-01\",\"2025-01-31\"],\"clause\":\"where\"},"
                + "{\"column\":\"br_cd\",\"table\":\"s\",\"op\":\"EQ\",\"literals\":[\"부산\"],\"clause\":\"where\"}],"
                + "\"group_by\":[{\"column\":\"CUST\",\"table\":\"s\"}],"
                + "\"order_by\":[{\"column\":\"sales_sum\",\"from_select\":true,\"direction\":\"DESC\"}],\"limit\":5}");

        assertThat(QuestionShape.groupKey(a, Set.of("Sales_Daily")))
                .isEqualTo(QuestionShape.groupKey(b, Set.of("sales_daily")));
    }

    /** 원 column 으로 거슬러 가지 못한 지표(COUNT(*)·column 끼리의 산술)도 별칭이 아니라 짚은 column 으로 읽는다. */
    @Test
    void 원_column_이_없는_지표도_별칭이_달라도_같은_질문이다() {
        Set<String> models = Set.of("orders");

        assertThat(QuestionShape.groupKey(breakdownOf("SELECT region, COUNT(*) AS cnt FROM orders GROUP BY region"), models))
                .isEqualTo(QuestionShape.groupKey(
                        breakdownOf("SELECT region, COUNT(*) AS order_count FROM orders GROUP BY region"), models))
                .isEqualTo(QuestionShape.groupKey(
                        breakdownOf("SELECT region, COUNT(*) FROM orders GROUP BY region"), models));
        assertThat(QuestionShape.groupKey(breakdownOf("SELECT SUM(price) - SUM(cost) AS margin FROM orders"), models))
                .isEqualTo(QuestionShape.groupKey(breakdownOf("SELECT SUM(cost) - SUM(price) AS profit FROM orders"), models))
                .isNotEqualTo(QuestionShape.groupKey(breakdownOf("SELECT SUM(price) - SUM(tax) AS margin FROM orders"), models));
        // 이름이 곧 원 column 인 지표는 그 이름이 원 column 이다 — 다른 column 의 합계와 한 묶음이 되지 않는다.
        assertThat(QuestionShape.groupKey(breakdownOf("SELECT SUM(amt) AS amt FROM orders"), models))
                .isEqualTo(QuestionShape.groupKey(breakdownOf("SELECT SUM(amt) AS total FROM orders"), models))
                .isNotEqualTo(QuestionShape.groupKey(breakdownOf("SELECT SUM(qty) AS qty FROM orders"), models));
    }

    /** 투영한 분류 기준을 table 한정자를 붙여 불러도 한정자를 버리는 규칙대로 같은 질문이다. */
    @Test
    void 투영한_분류_기준은_한정자를_붙여_불러도_같은_질문이다() {
        Set<String> models = Set.of("orders");

        assertThat(QuestionShape.groupKey(
                breakdownOf("SELECT region, SUM(amt) AS total FROM orders GROUP BY orders.region"), models))
                .isEqualTo(QuestionShape.groupKey(
                        breakdownOf("SELECT region, SUM(amt) AS total FROM orders GROUP BY region"), models));
    }

    @Test
    void 조건_column_분류_기준_쓴_Model_이_다르면_다른_질문이다() {
        String base = "{\"metrics\":[" + SUM_SALES + "],\"filters\":[{\"column\":\"br_cd\",\"op\":\"EQ\"}],"
                + "\"group_by\":[{\"column\":\"cust\"}],\"order_by\":[]}";
        String key = QuestionShape.groupKey(json(base), Set.of("sales_daily"));

        assertThat(QuestionShape.groupKey(json(base.replace("br_cd", "region")), Set.of("sales_daily"))).isNotEqualTo(key);
        assertThat(QuestionShape.groupKey(json(base.replace("\"cust\"", "\"item\"")), Set.of("sales_daily"))).isNotEqualTo(key);
        assertThat(QuestionShape.groupKey(json(base), Set.of("sales_monthly"))).isNotEqualTo(key);
        assertThat(QuestionShape.groupKey(json(base.replace("SUM", "AVG")), Set.of("sales_daily"))).isNotEqualTo(key);
    }

    @Test
    void 분해가_없으면_키가_없고_문장으로_물러난다() {
        assertThat(QuestionShape.groupKey(null, Set.of())).isNull();
        assertThat(QuestionShape.textKey("어제 매출  얼마야 ")).isEqualTo(QuestionShape.textKey("어제 매출 얼마야"));
        assertThat(QuestionShape.textKey("어제 매출 얼마야")).isNotEqualTo(QuestionShape.textKey("오늘 매출 얼마야"));
    }
}
