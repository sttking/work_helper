package com.daquv.quvi.service.nl2sql;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.nl2sql.SemanticExposure;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrievalApplier;
import com.daquv.quvi.service.sl.retrieval.TableRetrievalApplier.Narrowing;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — 분석 근거는 agent 가 받은 후보와 SQL 이 실제로 쓴 것을 사실대로 가른다. SQL 이 짚은
 * table 은 후보 밖이어도 "사용" 으로 남고, 대조하지 못한 Expression 은 "안 썼다" 로 보이지 않으며,
 * 점수는 사람에게 가는 근거에 실리지 않는다. Expression 의 사용 여부는 SQL 과 본문 중 어느 쪽이
 * table·column 을 physical 이름으로 썼든, 본문을 써 넣었든 EXPRESSION('name') 으로 불렀든 같다. Expression 이 후보가 된 이유는 Table 단계와 따로 실린다 — 순위가
 * 없으면 좁히지 않아 모두 후보였다는 사실이, Expression Linking 이 골랐으면 순위 없이 고른 사실이 대신 실린다.
 *
 * Rule: SLR-C22, SLR-C23, SLR-C24
 */
class AnalysisEvidenceTest {

    private static final String SQL = "SELECT b.branch_name, COUNT(DISTINCT d.cust_no) "
            + "FROM dlq_hist d JOIN cust c ON d.cust_no = c.cust_no JOIN branch b ON c.branch_cd = b.branch_cd "
            + "GROUP BY b.branch_name";

    private static SemanticExposure exposure() {
        SemanticExposure exposure = new SemanticExposure();
        Map<String, Integer> ranks = new LinkedHashMap<>();
        ranks.put("dlq_hist", 1);
        ranks.put("cust", 2);
        ranks.put("loan_acct", 3);
        exposure.recordNarrowing(new Narrowing(new LinkedHashSet<>(List.of("dlq_hist", "cust", "loan_acct", "branch")),
                ranks, Map.of("branch", "cust")));
        exposure.recordOfferedTables(List.of("dlq_hist", "cust", "loan_acct", "branch"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("expressions", List.of(
                Map.of("expr", "COUNT(DISTINCT dlq_hist.cust_no)", "description", "연체 고객 수"),
                Map.of("expr", "SUM(dlq_hist.dlq_amt)", "description", "연체 금액 합계")));
        schema.put("joins", List.of(Map.of("expr", "JOIN cust ON dlq_hist.cust_no = cust.cust_no")));
        exposure.recordSchema(schema, List.of("SUM(dlq_hist.dlq_amt)", "COUNT(DISTINCT dlq_hist.cust_no)"));
        return exposure;
    }

    private static ObjectNode build(SemanticExposure exposure, List<String> referenced, String sql) {
        Map<String, List<String>> columns = new LinkedHashMap<>();
        columns.put("dlq_hist", List.of("cust_no"));
        columns.put("branch", List.of("branch_name"));
        return AnalysisEvidence.build(exposure, List.of("dlq_hist", "cust", "loan_acct"), referenced, columns,
                Map.of("branch_name", "지점명"), sql, "postgres");
    }

    private static JsonNode model(ObjectNode evidence, String name) {
        for (JsonNode m : evidence.get("tables")) {
            if (name.equals(m.get("name").asText())) {
                return m;
            }
        }
        throw new AssertionError("no model " + name);
    }

    @Test
    void 후보와_선택과_사용을_가른다() {
        ObjectNode ev = build(exposure(), List.of("dlq_hist", "cust", "branch"), SQL);

        assertThat(model(ev, "dlq_hist").get("used").asBoolean()).isTrue();
        assertThat(model(ev, "dlq_hist").get("rank").asInt()).isEqualTo(1);
        assertThat(model(ev, "loan_acct").get("selected").asBoolean()).isTrue();
        assertThat(model(ev, "loan_acct").get("used").asBoolean()).isFalse();
        assertThat(model(ev, "branch").get("joined_from").asText()).isEqualTo("cust");
        assertThat(model(ev, "branch").get("columns").get(0).get("label").asText()).isEqualTo("지점명");
    }

    @Test
    void 후보_밖에서_짚은_Model_도_사용으로_남는다() {
        ObjectNode ev = build(exposure(), List.of("dlq_hist", "card_hist"), SQL);

        JsonNode outside = model(ev, "card_hist");
        assertThat(outside.get("offered").asBoolean()).isFalse();
        assertThat(outside.get("used").asBoolean()).isTrue();
    }

    @Test
    void SQL_에_든_Expression_만_사용이고_순위는_Retrieval_순서다() {
        ObjectNode ev = build(exposure(), List.of("dlq_hist"), SQL);

        assertThat(ev.get("fragments_matched").asBoolean()).isTrue();
        JsonNode count = ev.get("expressions").get(0);
        assertThat(count.get("expr").asText()).isEqualTo("COUNT(DISTINCT dlq_hist.cust_no)");
        assertThat(count.get("used").asBoolean()).isTrue();
        assertThat(count.get("rank").asInt()).isEqualTo(2);
        assertThat(ev.get("expressions").get(1).get("used").asBoolean()).isFalse();
    }

    @Test
    void Expression_단계가_좁히지_않았으면_Table_단계가_좁혔어도_모두_후보였다고_적는다() {
        SemanticExposure exposure = exposure();
        SemanticExposure small = new SemanticExposure();
        small.recordNarrowing(exposure.narrowing());
        small.recordOfferedTables(exposure.offeredTables());
        small.recordSchema(Map.of(
                "expressions", List.of(Map.of("expr", "COUNT(DISTINCT dlq_hist.cust_no)", "description", "연체 고객 수")),
                "joins", List.of(Map.of("expr", "JOIN cust ON dlq_hist.cust_no = cust.cust_no"))), List.of());

        ObjectNode ev = build(small, List.of("dlq_hist"), SQL);

        assertThat(ev.get("narrowed").asBoolean()).isTrue();
        assertThat(ev.get("expressions_narrowed").asBoolean()).isFalse();
        JsonNode expression = ev.get("expressions").get(0);
        assertThat(expression.has("rank")).isFalse();
        assertThat(expression.get("not_narrowed").asBoolean()).isTrue();
        assertThat(ev.get("joins").get(0).has("not_narrowed")).isFalse();
        assertThat(build(exposure, List.of("dlq_hist"), SQL).get("expressions_narrowed").asBoolean()).isTrue();
    }

    @Test
    void 좁힌_기록과_좁히지_않은_기록이_섞이면_Expression_마다_이유가_따로다() {
        SemanticExposure exposure = exposure();
        // 프롬프트는 좁혔고, 뒤에 찾아 읽은 작은 묶음은 좁히지 않았다. 앞서 순위로 실린 것은 그 순위를 지킨다.
        exposure.recordSchema(Map.of("expressions", List.of(
                Map.of("expr", "SUM(dlq_hist.dlq_amt)", "description", "연체 금액 합계"),
                Map.of("expr", "MAX(dlq_hist.dlq_days)", "description", "최장 연체 일수"))), List.of());

        ObjectNode ev = build(exposure, List.of("dlq_hist"), SQL);

        assertThat(ev.get("expressions_narrowed").asBoolean()).isTrue();
        JsonNode ranked = ev.get("expressions").get(1);
        assertThat(ranked.get("rank").asInt()).isEqualTo(1);
        assertThat(ranked.has("not_narrowed")).isFalse();
        JsonNode lookedUp = ev.get("expressions").get(2);
        assertThat(lookedUp.get("expr").asText()).isEqualTo("MAX(dlq_hist.dlq_days)");
        assertThat(lookedUp.has("rank")).isFalse();
        assertThat(lookedUp.get("not_narrowed").asBoolean()).isTrue();
    }

    @Test
    void Expression_Linking_이_고른_Expression_은_순위가_아니라_고른_사실이_이유다() {
        SemanticExposure exposure = new SemanticExposure();
        // 판정이 남긴 목록은 묶음 순서다 — 그 자리를 순위로 적으면 질문과 가까운 순서처럼 읽힌다.
        exposure.recordSchema(Map.of("expressions", List.of(
                Map.of("expr", "COUNT(DISTINCT dlq_hist.cust_no)", "description", "연체 고객 수"),
                Map.of("expr", "SUM(dlq_hist.dlq_amt)", "description", "연체 금액 합계"))),
                new ExpressionRetrievalApplier.Kept(List.of("COUNT(DISTINCT dlq_hist.cust_no)", "SUM(dlq_hist.dlq_amt)"),
                        true));
        // 뒤에 GetTableSchema 가 lexical 순위로 다시 실어도 프롬프트에 오른 이유가 그 후보의 이유다.
        exposure.recordSchema(Map.of("expressions", List.of(
                Map.of("expr", "SUM(dlq_hist.dlq_amt)", "description", "연체 금액 합계"))),
                List.of("SUM(dlq_hist.dlq_amt)"));

        ObjectNode ev = build(exposure, List.of("dlq_hist"), SQL);

        assertThat(ev.get("expressions_narrowed").asBoolean()).isTrue();
        for (JsonNode expression : ev.get("expressions")) {
            assertThat(expression.has("rank")).as(expression.get("expr").asText()).isFalse();
            assertThat(expression.get("linked").asBoolean()).isTrue();
            assertThat(expression.has("not_narrowed")).isFalse();
        }
    }

    @Test
    void Expression_과_SQL_이_서로_다른_이름_공간으로_써도_사용으로_본다() {
        SemanticExposure exposure = new SemanticExposure();
        exposure.recordOfferedTables(List.of("연체이력"));
        exposure.recordSchema(Map.of("expressions", List.of(
                Map.of("expr", "SUM(연체이력.연체금액)", "description", "연체 금액 합계"),
                Map.of("expr", "COUNT(DISTINCT dlq_hist.cust_no)", "description", "연체 고객 수"))), List.of());
        exposure.recordNames(Map.of("semantic_tables", List.of(Map.of(
                "name", "연체이력",
                "node_relation", Map.of("alias", "dlq_hist"),
                "columns", List.of(Map.of("name", "연체금액", "column", "dlq_amt"),
                        Map.of("name", "고객번호", "column", "cust_no"))))), List.of("연체이력"));

        // 본문은 semantic 이름, SQL 은 physical 이름 — 그리고 그 반대.
        ObjectNode physicalSql = AnalysisEvidence.build(exposure, List.of(), List.of("연체이력"), Map.of(), Map.of(),
                "SELECT SUM(d.dlq_amt), COUNT(DISTINCT d.cust_no) FROM dlq_hist d", "postgres");
        ObjectNode semanticSql = AnalysisEvidence.build(exposure, List.of(), List.of("연체이력"), Map.of(), Map.of(),
                "SELECT SUM(연체금액), COUNT(DISTINCT 고객번호) FROM 연체이력", "postgres");

        for (ObjectNode ev : List.of(physicalSql, semanticSql)) {
            assertThat(ev.get("expressions")).allSatisfy(e -> assertThat(e.get("used").asBoolean()).isTrue());
        }
    }

    @Test
    void EXPRESSION_으로_이름을_불러_쓴_Expression_도_사용이다() {
        SemanticExposure exposure = new SemanticExposure();
        exposure.recordSchema(Map.of("dialect", "postgres", "expressions", List.of(
                Map.of("name", "overdue_amount", "expr", "SUM(CASE WHEN EXPRESSION('long_overdue') THEN dlq_hist.dlq_amt END)"),
                Map.of("name", "long_overdue", "expr", "dlq_hist.dlq_days > 30"),
                Map.of("name", "overdue_customers", "expr", "COUNT(DISTINCT dlq_hist.cust_no)"))), List.of());

        // 이름의 대소문자는 실행처럼 접는다. 불린 본문이 다시 부른 것도 그 SQL 이 쓴 것이다.
        ObjectNode ev = AnalysisEvidence.build(exposure, List.of(), List.of("dlq_hist"), Map.of(), Map.of(),
                "SELECT EXPRESSION('Overdue_Amount') FROM dlq_hist d", "postgres");

        assertThat(ev.get("fragments_matched").asBoolean()).isTrue();
        assertThat(ev.get("expressions").get(0).get("used").asBoolean()).isTrue();
        assertThat(ev.get("expressions").get(1).get("used").asBoolean()).isTrue();
        assertThat(ev.get("expressions").get(2).get("used").asBoolean()).isFalse();
    }

    @Test
    void 대조하지_못하면_사용_여부를_싣지_않는다() {
        ObjectNode ev = build(exposure(), List.of("dlq_hist"), "SELECT FROM WHERE (((");

        assertThat(ev.get("fragments_matched").asBoolean()).isFalse();
        ev.get("expressions").forEach(e -> assertThat(e.has("used")).isFalse());
        ev.get("joins").forEach(j -> assertThat(j.has("used")).isFalse());
    }

    @Test
    void 본문을_읽지_못한_Expression_만_사용_여부를_싣지_않는다() {
        SemanticExposure exposure = new SemanticExposure();
        exposure.recordSchema(Map.of("expressions", List.of(
                Map.of("expr", "COUNT(DISTINCT dlq_hist.cust_no)"),
                Map.of("expr", "SUM((((")), "joins", List.of()), List.of());
        ObjectNode ev = build(exposure, List.of("dlq_hist"), SQL);

        assertThat(ev.get("fragments_matched").asBoolean()).isTrue();
        assertThat(ev.get("expressions").get(0).get("used").asBoolean()).isTrue();
        assertThat(ev.get("expressions").get(1).has("used")).isFalse();
    }

    @Test
    void 분석하지_못한_SQL_이면_Model_의_사용_여부를_싣지_않는다() {
        ObjectNode ev = build(exposure(), null, SQL);

        ev.get("tables").forEach(m -> assertThat(m.has("used")).isFalse());
    }

    @Test
    void 후보로만_남은_Model_은_상한까지_싣고_나머지는_수로_남긴다() {
        SemanticExposure exposure = exposure();
        List<String> many = new ArrayList<>();
        for (int i = 0; i < AnalysisEvidence.MAX_OFFERED_ONLY + 5; i++) {
            many.add("extra_" + i);
        }
        exposure.recordOfferedTables(many);

        ObjectNode ev = build(exposure, List.of("dlq_hist", "cust", "branch"), SQL);

        assertThat(model(ev, "dlq_hist").get("used").asBoolean()).isTrue();
        assertThat(model(ev, "loan_acct").get("selected").asBoolean()).isTrue();
        long plain = 0;
        for (JsonNode m : ev.get("tables")) {
            if (!m.get("used").asBoolean() && !m.get("selected").asBoolean() && !m.has("looked_up")) {
                plain++;
            }
        }
        assertThat(plain).isEqualTo(AnalysisEvidence.MAX_OFFERED_ONLY);
        assertThat(ev.get("tables_omitted").asInt()).isEqualTo(5);
    }

    @Test
    void 기록에는_수만_센_후보도_이름으로_남고_닫힌_것은_빠진다() {
        SemanticExposure exposure = exposure();
        List<String> many = new ArrayList<>();
        for (int i = 0; i < AnalysisEvidence.MAX_OFFERED_ONLY + 5; i++) {
            many.add("extra_" + i);
        }
        exposure.recordOfferedTables(many);
        exposure.recordDenied(List.of("extra_" + (AnalysisEvidence.MAX_OFFERED_ONLY + 4)));
        ObjectNode ev = build(exposure, List.of("dlq_hist", "cust", "branch"), SQL);

        JsonNode recorded = AnalysisEvidence.forRecord(ev, exposure);

        assertThat(recorded.has("tables_omitted")).isFalse();
        JsonNode last = model((ObjectNode) recorded, "extra_" + (AnalysisEvidence.MAX_OFFERED_ONLY + 3));
        assertThat(last.get("offered").asBoolean()).isTrue();
        assertThat(last.get("selected").asBoolean()).isFalse();
        assertThat(last.get("used").asBoolean()).isFalse();
        assertThat(recorded.get("tables")).extracting(m -> m.get("name").asText())
                .doesNotHaveDuplicates()
                .doesNotContain("extra_" + (AnalysisEvidence.MAX_OFFERED_ONLY + 4))
                .hasSize(4 + AnalysisEvidence.MAX_OFFERED_ONLY + 4);
        // 화면에 나가는 근거는 그대로다
        assertThat(ev.get("tables_omitted").asInt()).isEqualTo(4);
        ObjectNode within = build(exposure(), List.of("dlq_hist"), SQL);
        assertThat(AnalysisEvidence.forRecord(within, exposure())).isSameAs(within);
    }

    @Test
    void 점수는_싣지_않는다() {
        String json = build(exposure(), List.of("dlq_hist"), SQL).toString();

        assertThat(json).doesNotContain("score");
    }
}
