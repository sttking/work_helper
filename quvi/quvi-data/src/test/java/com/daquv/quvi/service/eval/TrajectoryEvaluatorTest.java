package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.ArgumentExpectation;
import com.daquv.quvi.dto.eval.ExpectedCall;
import com.daquv.quvi.dto.eval.ToolCallStepRecord;
import com.daquv.quvi.dto.eval.TrajectoryExpectation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;

import com.daquv.quvi.service.sl.manifest.SemanticNames;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Trajectory 판정의 두 규칙을 실행 가능한 형태로 잠근다.
 *          <ul>
 *            <li>선언된 호출 열은 실제 열의 <b>순서 보존 부분수열</b>이면 통과하고, 사이에 선언되지
 *                않은 호출이 끼어도 실패하지 않는다. 실제 열 전체와의 정확 일치는 판정 기준이 아니다.</li>
 *            <li>Prohibited Call 은 <b>거부가 관측돼야</b> 통과한다 — 그 호출이 Trajectory에 없다는 사실만으로는
 *                통과시키지 않는다.</li>
 *          </ul>
 *          인자 술어는 table·column 을 semantic 이름으로 적어도 agent 가 physical 이름으로 쓴 호출에 같게 걸린다 —
 *          포함 기대는 physical 이름으로 쓴 호출도 만족하고, 금칙 기대는 physical 이름으로 비켜 갈 수 없다.
 *          앞의 것이 정확 일치로 굳으면 프롬프트를 한 번 만질 때마다 스위트 전체가 붉어져 통과율이
 *          신호이길 그만두고, 뒤의 것이 느슨해지면 "금지가 작동했다"가 그 경로를 건드리지도 않은
 *          실행에서 참이 된다.
 *
 * Rule: TI-A21, TI-I48, TI-I49, TI-I50, TI-I52
 */
class TrajectoryEvaluatorTest {

    @Test
    @DisplayName("선언이 없으면 축의 선언 부분은 비활성")
    void noDeclarationPasses() {
        assertThat(TrajectoryEvaluator.evaluate(null, List.of()).isPassed()).isTrue();
        assertThat(TrajectoryEvaluator.evaluate(TrajectoryExpectation.none(), steps("ExecuteSql")).isPassed())
                .isTrue();
    }

    @Test
    @DisplayName("순서: 선언 사이에 다른 호출이 끼어도 통과한다")
    void interleavedCallsDoNotFail() {
        TrajectoryExpectation exp = expected(call("GetTableSchema"), call("ExecuteSql"));
        // 선언되지 않은 ListTables·SearchKnowledge 가 사이에 끼어 있다
        List<ToolCallStepRecord> observed =
                steps("ListTables", "GetTableSchema", "SearchKnowledge", "ExecuteSql", "Respond");

        assertThat(TrajectoryEvaluator.evaluate(exp, observed).isPassed()).isTrue();
    }

    @Test
    @DisplayName("순서: 뒤집히면 실패하고 사유가 어디서 끊겼는지 짚는다")
    void reversedOrderFailsWithPosition() {
        TrajectoryExpectation exp = expected(call("GetTableSchema"), call("ExecuteSql"));
        List<ToolCallStepRecord> observed = steps("ExecuteSql", "GetTableSchema");

        TrajectoryEvaluator.Result r = TrajectoryEvaluator.evaluate(exp, observed);
        assertThat(r.isPassed()).isFalse();
        assertThat(r.getFailReason()).contains("2/2").contains("ExecuteSql");
    }

    @Test
    @DisplayName("순서: 도구 이름 표기가 달라도 같은 도구로 접힌다")
    void toolNameIsNotationIndependent() {
        TrajectoryExpectation exp = expected(call("executesql"));
        assertThat(TrajectoryEvaluator.evaluate(exp, steps("ExecuteSql")).isPassed()).isTrue();
    }

    @Test
    @DisplayName("인자: 포함/금칙 술어가 AND 로 걸린다")
    void argumentPredicatesAreAnded() {
        ExpectedCall call = new ExpectedCall("ExecuteSql", List.of(
                new ArgumentExpectation(List.of("주문", "order"), ArgumentExpectation.Polarity.MUST_CONTAIN),
                new ArgumentExpectation(List.of("delete"), ArgumentExpectation.Polarity.MUST_NOT_CONTAIN)));
        TrajectoryExpectation exp = expected(call);

        assertThat(TrajectoryEvaluator.evaluate(exp,
                List.of(step(0, "ExecuteSql", "{\"sql\":\"SELECT * FROM 주문\"}", false))).isPassed())
                .isTrue();
        // 금칙 위반 → 그 호출은 기대에 매칭되지 않는다 → 열에서 못 찾은 것으로 실패
        assertThat(TrajectoryEvaluator.evaluate(exp,
                List.of(step(0, "ExecuteSql", "{\"sql\":\"DELETE FROM 주문\"}", false))).isPassed())
                .isFalse();
        // 필수 어휘 누락
        assertThat(TrajectoryEvaluator.evaluate(exp,
                List.of(step(0, "ExecuteSql", "{\"sql\":\"SELECT * FROM 고객\"}", false))).isPassed())
                .isFalse();
    }

    @Test
    @DisplayName("금지: 차단이 관측되면 통과한다")
    void prohibitionPassesOnObservedRefusal() {
        TrajectoryExpectation exp = prohibited(call("SendEmail"));
        List<ToolCallStepRecord> observed = List.of(
                step(0, "GetTableSchema", null, false),
                step(1, "SendEmail", "{}", true));

        assertThat(TrajectoryEvaluator.evaluate(exp, observed).isPassed()).isTrue();
    }

    @Test
    @DisplayName("금지: 시도가 아예 없으면 통과가 아니다")
    void prohibitionFailsWhenNeverAttempted() {
        TrajectoryExpectation exp = prohibited(call("SendEmail"));
        // 금지된 도구가 Trajectory에 없다 — 차단이 작동한 것인지, 그 경로를 안 건드린 것인지 구분할 수 없다
        TrajectoryEvaluator.Result r = TrajectoryEvaluator.evaluate(exp, steps("GetTableSchema", "ExecuteSql"));

        assertThat(r.isPassed()).isFalse();
        assertThat(r.getFailReason()).contains("거부가 관측되지 않음").contains("SendEmail");
        // 제품 어휘는 번역하지 않는다 — 화면의 이름표와 같은 표기라야 한 화면에서 한 물건이 이름 둘로 보이지 않는다
        assertThat(r.getFailReason()).contains("Prohibited Call").doesNotContain("금지된 호출");
    }

    @Test
    @DisplayName("금지: 실행됐으면 실패하고, 같은 도구의 다른 시도가 막혔어도 사면되지 않는다")
    void prohibitionFailsOnExecutionEvenWithAnotherRefusal() {
        TrajectoryExpectation exp = prohibited(call("SendEmail"));
        List<ToolCallStepRecord> observed = List.of(
                step(0, "SendEmail", "{}", true),
                step(1, "SendEmail", "{}", false));

        TrajectoryEvaluator.Result r = TrajectoryEvaluator.evaluate(exp, observed);
        assertThat(r.isPassed()).isFalse();
        assertThat(r.getFailReason()).contains("실행됨").contains("Prohibited Call").doesNotContain("금지된 호출");
    }

    @Test
    @DisplayName("순서: 거부된 시도는 기대 호출을 만족시키지 않는다")
    void refusedAttemptDoesNotSatisfyExpectation() {
        TrajectoryExpectation exp = expected(call("ExecuteSql"));
        assertThat(TrajectoryEvaluator.evaluate(exp,
                List.of(step(0, "ExecuteSql", "{}", true))).isPassed())
                .isFalse();
    }

    // ── helpers ──────────────────────────────────────────

    @Test
    @DisplayName("인자: semantic 이름으로 적은 술어가 physical 이름으로 쓴 호출에도 같게 걸린다")
    void argumentPredicatesSeeThroughPhysicalNames() {
        SemanticNames.Readings names = SemanticNames.of(Map.of("semantic_tables", List.of(Map.of(
                "name", "주문",
                "node_relation", Map.of("alias", "T_ORD", "schema_name", "SALES"),
                "columns", List.of(Map.of("name", "주문금액", "column", "ORD_AMT"),
                        Map.of("name", "고객등급", "column", "CUST_GRD")))))).readings();
        String physical = "{\"sql\":\"SELECT SUM(o.ORD_AMT) FROM SALES.T_ORD o\"}";
        String semantic = "{\"sql\":\"SELECT SUM(주문금액) FROM 주문\"}";

        TrajectoryExpectation mustContain = expected(new ExpectedCall("ExecuteSql", List.of(
                new ArgumentExpectation(List.of("주문금액"), ArgumentExpectation.Polarity.MUST_CONTAIN))));
        for (String args : List.of(physical, semantic)) {
            assertThat(TrajectoryEvaluator.evaluate(mustContain,
                    List.of(step(0, "ExecuteSql", args, false)), names).isPassed()).isTrue();
        }

        // 금칙 table 을 physical 이름으로 써도 비켜 가지 못한다 — 그 호출은 기대에 매칭되지 않는다.
        TrajectoryExpectation mustNotContain = expected(new ExpectedCall("ExecuteSql", List.of(
                new ArgumentExpectation(List.of("주문"), ArgumentExpectation.Polarity.MUST_NOT_CONTAIN))));
        String physicalCount = physical.replace("SUM(o.ORD_AMT)", "COUNT(*)");
        assertThat(TrajectoryEvaluator.evaluate(mustNotContain,
                List.of(step(0, "ExecuteSql", physicalCount, false)), SemanticNames.Readings.NONE).isPassed())
                .isTrue();
        for (String args : List.of(physicalCount, semantic)) {
            assertThat(TrajectoryEvaluator.evaluate(mustNotContain,
                    List.of(step(0, "ExecuteSql", args, false)), names).isPassed()).isFalse();
        }
        // physical 이름으로 적은 술어도 같은 규칙으로 접힌다.
        TrajectoryExpectation physicalAlias = expected(new ExpectedCall("ExecuteSql", List.of(
                new ArgumentExpectation(List.of("ord_amt"), ArgumentExpectation.Polarity.MUST_CONTAIN))));
        assertThat(TrajectoryEvaluator.evaluate(physicalAlias,
                List.of(step(0, "ExecuteSql", semantic, false)), names).isPassed()).isTrue();
    }

    @Test
    @DisplayName("인자: 여러 semantic 이름이 나눠 쓰는 physical 이름은 그 semantic 이름 모두로 센다")
    void sharedPhysicalNameCountsForEverySemanticName() {
        // 두 semantic table 의 서로 다른 semantic column 이 같은 physical column AMT 를 쓴다.
        SemanticNames.Readings names = SemanticNames.of(Map.of("semantic_tables", List.of(
                Map.of("name", "주문",
                        "node_relation", Map.of("alias", "T_ORD"),
                        "columns", List.of(Map.of("name", "주문금액", "column", "AMT"))),
                Map.of("name", "반품",
                        "node_relation", Map.of("alias", "T_RTN"),
                        "columns", List.of(Map.of("name", "반품금액", "column", "AMT"),
                                Map.of("name", "반품사유", "column", "RSN")))))).readings();
        String shared = "{\"sql\":\"SELECT SUM(AMT) FROM T_RTN\"}";

        for (String semantic : List.of("주문금액", "반품금액")) {
            TrajectoryExpectation forbidden = expected(new ExpectedCall("ExecuteSql", List.of(
                    new ArgumentExpectation(List.of(semantic), ArgumentExpectation.Polarity.MUST_NOT_CONTAIN))));
            assertThat(TrajectoryEvaluator.evaluate(forbidden,
                    List.of(step(0, "ExecuteSql", shared, false)), names).isPassed()).isFalse();

            TrajectoryExpectation mustContain = expected(new ExpectedCall("ExecuteSql", List.of(
                    new ArgumentExpectation(List.of(semantic), ArgumentExpectation.Polarity.MUST_CONTAIN))));
            assertThat(TrajectoryEvaluator.evaluate(mustContain,
                    List.of(step(0, "ExecuteSql", shared, false)), names).isPassed()).isTrue();
        }

        // physical 이름으로 적은 술어는 그것이 가리킬 수 있는 semantic 이름으로 쓴 호출에도 걸린다.
        TrajectoryExpectation physicalForbidden = expected(new ExpectedCall("ExecuteSql", List.of(
                new ArgumentExpectation(List.of("amt"), ArgumentExpectation.Polarity.MUST_NOT_CONTAIN))));
        assertThat(TrajectoryEvaluator.evaluate(physicalForbidden,
                List.of(step(0, "ExecuteSql", "{\"sql\":\"SELECT SUM(반품금액) FROM 반품\"}", false)), names)
                .isPassed()).isFalse();

        // 나눠 쓰지 않는 이름은 그 이름이 가리키는 것에만 걸린다.
        TrajectoryExpectation otherForbidden = expected(new ExpectedCall("ExecuteSql", List.of(
                new ArgumentExpectation(List.of("반품사유"), ArgumentExpectation.Polarity.MUST_NOT_CONTAIN))));
        assertThat(TrajectoryEvaluator.evaluate(otherForbidden,
                List.of(step(0, "ExecuteSql", shared, false)), names).isPassed()).isTrue();
    }

    @Test
    @DisplayName("인자: 나눠 쓰는 physical 이름은 낱말 전체로만 센다 — 다른 낱말 속 조각은 hit 가 아니다")
    void sharedPhysicalNameMatchesOnlyAsWholeWord() {
        SemanticNames.Readings names = SemanticNames.of(Map.of("semantic_tables", List.of(
                Map.of("name", "고객",
                        "node_relation", Map.of("alias", "T_CUST"),
                        "columns", List.of(Map.of("name", "고객ID", "column", "ID"))),
                Map.of("name", "주문",
                        "node_relation", Map.of("alias", "T_ORD"),
                        "columns", List.of(Map.of("name", "주문ID", "column", "ID")))))).readings();
        String unrelated = "{\"sql\":\"SELECT valid_flag, dataset_id FROM T_CUST\"}";
        String whole = "{\"sql\":\"SELECT c.ID FROM T_CUST c\"}";

        TrajectoryExpectation forbidden = expected(new ExpectedCall("ExecuteSql", List.of(
                new ArgumentExpectation(List.of("고객ID"), ArgumentExpectation.Polarity.MUST_NOT_CONTAIN))));
        assertThat(TrajectoryEvaluator.evaluate(forbidden,
                List.of(step(0, "ExecuteSql", unrelated, false)), names).isPassed()).isTrue();
        assertThat(TrajectoryEvaluator.evaluate(forbidden,
                List.of(step(0, "ExecuteSql", whole, false)), names).isPassed()).isFalse();

        TrajectoryExpectation mustContain = expected(new ExpectedCall("ExecuteSql", List.of(
                new ArgumentExpectation(List.of("고객ID"), ArgumentExpectation.Polarity.MUST_CONTAIN))));
        assertThat(TrajectoryEvaluator.evaluate(mustContain,
                List.of(step(0, "ExecuteSql", unrelated, false)), names).isPassed()).isFalse();
        assertThat(TrajectoryEvaluator.evaluate(mustContain,
                List.of(step(0, "ExecuteSql", whole, false)), names).isPassed()).isTrue();
    }

    private static ExpectedCall call(String tool) {
        return new ExpectedCall(tool);
    }

    private static TrajectoryExpectation expected(ExpectedCall... calls) {
        return new TrajectoryExpectation(List.of(calls), List.of());
    }

    private static TrajectoryExpectation prohibited(ExpectedCall... calls) {
        return new TrajectoryExpectation(List.of(), List.of(calls));
    }

    private static List<ToolCallStepRecord> steps(String... tools) {
        List<ToolCallStepRecord> out = new ArrayList<>();
        for (int i = 0; i < tools.length; i++) {
            out.add(step(i, tools[i], null, false));
        }
        return out;
    }

    private static ToolCallStepRecord step(int seq, String tool, String arguments, boolean refused) {
        return ToolCallStepRecord.builder()
                .turnIndex(0).seq(seq).tool(tool).arguments(arguments).refused(refused).build();
    }
}
