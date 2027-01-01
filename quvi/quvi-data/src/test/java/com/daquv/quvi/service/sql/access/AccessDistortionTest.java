package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 좁아지는 것 자체는 정상이고(볼 수 있는 행만 존재한다), 좁아짐이 "덜 나온다"가
 * 아니라 <b>"다르게 나온다"</b>로 바뀌는 자리만 왜곡으로 센다. 이 구분이 무너지면 경고가 모든 답에
 * 떠서 아무도 안 읽고, 그러면 이 신호가 없애려던 "틀렸다는 신호 없음"으로 되돌아간다.
 *
 * <p>판정은 셰이핑이 이미 파싱해 둔 트리 하나로 한다 — 추가 파싱도 쿼리 재실행도 없다.
 *
 * Rule: AS-C2
 */
@DisplayName("RLS 왜곡 문맥 판정")
class AccessDistortionTest {

    private static Map<String, Object> deptRule() {
        return empWith(List.of(Map.of("type", "where", "enforcement", "mandatory", "expression", "DEPT_NO = 'A'")));
    }

    private static Map<String, Object> empWith(List<Map<String, Object>> accessRules) {
        return Map.of("semantic_tables", List.of(Map.of(
                        "name", "emp",
                        "node_relation", Map.of("alias", "emp_info"),
                        "columns", List.of(Map.of("name", "dept", "column", "DEPT_NO")),
                        "access_rules", accessRules)),
                "expressions", List.of());
    }

    private static ShapeResult shape(String sql) {
        return AccessShaper.shape(sql, "postgres", deptRule());
    }

    @Test
    @DisplayName("그냥 좁아지기만 하면 왜곡이 아니다")
    void plainNarrowingIsNotDistortion() {
        assertThat(shape("SELECT name FROM emp_info WHERE hired > '2020-01-01'")
                .getDistortionContexts()).isEmpty();
    }

    @Test
    @DisplayName("NOT IN 서브쿼리 안이면 부정 문맥")
    void notInSubqueryIsNegation() {
        assertThat(shape("SELECT id FROM asset WHERE id NOT IN (SELECT id FROM emp_info)")
                .getDistortionContexts()).contains(AccessDistortion.NEGATION);
    }

    @Test
    @DisplayName("NOT EXISTS 서브쿼리 안이면 부정 문맥")
    void notExistsSubqueryIsNegation() {
        assertThat(shape("SELECT id FROM asset a WHERE NOT EXISTS"
                + " (SELECT 1 FROM emp_info e WHERE e.id = a.id)")
                .getDistortionContexts()).contains(AccessDistortion.NEGATION);
    }

    @Test
    @DisplayName("바깥 SELECT 의 NOT EXISTS 는 그 안에 없는 source 를 물들이지 않는다")
    void negationDoesNotLeakToSiblingSources() {
        assertThat(shape("SELECT id FROM emp_info e WHERE NOT EXISTS"
                + " (SELECT 1 FROM asset a WHERE a.id = e.id)")
                .getDistortionContexts()).doesNotContain(AccessDistortion.NEGATION);
    }

    @Test
    @DisplayName("EXCEPT 피연산자면 집합 차집합")
    void exceptOperandIsSetDifference() {
        assertThat(shape("SELECT id FROM asset EXCEPT SELECT id FROM emp_info")
                .getDistortionContexts()).contains(AccessDistortion.SET_DIFFERENCE);
    }

    @Test
    @DisplayName("LEFT JOIN + IS NULL 은 부정을 조인으로 쓴 관용구다")
    void leftJoinIsNullIsAntiJoin() {
        assertThat(shape("SELECT a.id FROM asset a LEFT JOIN emp_info e ON e.id = a.id"
                + " WHERE e.id IS NULL")
                .getDistortionContexts()).contains(AccessDistortion.ANTI_JOIN);
    }

    @Test
    @DisplayName("같은 LEFT JOIN 이라도 IS NOT NULL 이면 관용구가 아니다")
    void leftJoinIsNotNullIsNotAntiJoin() {
        assertThat(shape("SELECT a.id FROM asset a LEFT JOIN emp_info e ON e.id = a.id"
                + " WHERE e.id IS NOT NULL")
                .getDistortionContexts()).doesNotContain(AccessDistortion.ANTI_JOIN);
    }

    @Test
    @DisplayName("집계 아래면 분모가 가시 행으로 좁혀진다")
    void aggregateNarrowsTheDenominator() {
        assertThat(shape("SELECT COUNT(*) FROM emp_info").getDistortionContexts())
                .contains(AccessDistortion.AGGREGATE);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"STDDEV(salary)", "STDDEV_SAMP(salary)", "VARIANCE(salary)", "MEDIAN(salary)",
            "STRING_AGG(name, ',')"})
    @DisplayName("승격되지 않은 집계 함수도 같은 집계다 — STDDEV 만 안내가 빠지면 안 된다")
    void unpromotedAggregatesCountTheSame(String aggregate) {
        assertThat(shape("SELECT " + aggregate + " FROM emp_info").getDistortionContexts())
                .contains(AccessDistortion.AGGREGATE);
    }

    @Test
    @DisplayName("바깥 층의 집계도 센다 — 파생 테이블 안에 있어도 접히는 건 같다")
    void aggregateInAnOuterLevelCounts() {
        assertThat(shape("SELECT COUNT(*) FROM (SELECT id FROM emp_info) x")
                .getDistortionContexts()).contains(AccessDistortion.AGGREGATE);
    }

    @Test
    @DisplayName("무관한 스칼라 서브쿼리의 집계는 바깥 층을 집계로 만들지 않는다")
    void aggregateInAnUnrelatedSubqueryDoesNotCount() {
        assertThat(shape("SELECT name, (SELECT COUNT(*) FROM asset) FROM emp_info")
                .getDistortionContexts()).doesNotContain(AccessDistortion.AGGREGATE);
    }

    @Test
    @DisplayName("열 규칙만 걸린 source 는 행이 빠지지 않아 집계 아래여도 왜곡이 아니다")
    void columnRuleAloneIsNotDistortion() {
        ShapeResult result = AccessShaper.shape("SELECT COUNT(*) FROM emp_info", "postgres",
                empWith(List.of(Map.of("type", "column", "enforcement", "mandatory", "expression", "DEPT_NO"))));

        assertThat(result.isApplied()).isTrue();
        assertThat(result.getDistortionContexts()).isEmpty();
    }

    @Test
    @DisplayName("열 규칙이 함께 걸려도 행 규칙이 좁힌 source 는 그대로 센다")
    void rowRuleBesideColumnRuleStillCounts() {
        ShapeResult result = AccessShaper.shape("SELECT COUNT(*) FROM emp_info", "postgres",
                empWith(List.of(
                        Map.of("type", "column", "enforcement", "mandatory", "expression", "DEPT_NO"),
                        Map.of("type", "where", "enforcement", "mandatory", "expression", "DEPT_NO = 'A'"))));

        assertThat(result.getDistortionContexts()).contains(AccessDistortion.AGGREGATE);
    }

    @Test
    @DisplayName("셰이핑이 안 걸리면 판정도 비어 있다")
    void noShapingNoContexts() {
        assertThat(shape("SELECT id FROM asset").getDistortionContexts()).isEmpty();
    }
}
