package com.daquv.quvi.service.trace;

import com.daquv.quvi.dto.nl2sql.SqlAttempt;
import com.daquv.quvi.service.trace.TraceReading.Call;
import com.daquv.quvi.service.trace.TraceReading.Item;
import com.daquv.quvi.service.trace.TraceReading.Step;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

/**
 * Purpose: invariant — 실행 기록이 무슨 뜻인지(버려진 LLM 호출 · SQL 시도의 주인 Node · 사용자가 받은 표 · 답의 표 ·
 * 오류 turn 의 실패 지점 · 하위 발화가 붙을 Node)는 quvi-data 가 한 번 내리고, 화면과 agent 가 같은 답을 받는다.
 *
 * <p>이 주장이 무너지면 콘솔과 agent 가 같은 turn 에 다른 답을 하고, quvi-data 의 Node 재시도 방식이 바뀔 때 화면만 조용히
 * 틀린다.
 *
 * Rule: TR-I18, WI-C15
 */
class TraceReadingTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 9, 9, 0, 0);

    @Test
    void 하위_발화는_시작한_때_돌던_Node_에_붙고_시작_시각이_없으면_안_붙는다() {
        List<Step> steps = List.of(
                step("n-a", "classifyIntent", "completed", 0, 1_000),
                step("n-b", "askData", "completed", 1_000, 9_000));
        List<TraceReading.SubRun> subRuns = List.of(
                new TraceReading.SubRun("w-during-ask", T0.plusSeconds(3)),
                new TraceReading.SubRun("w-during-classify", T0.plusNanos(500_000_000)),
                new TraceReading.SubRun("w-no-start", null));

        TraceReading reading = TraceReading.of(steps, false, T0, List.of(), List.of(), subRuns);

        assertThat(reading.subRunOwners()).containsOnly(
                entry("w-during-ask", "n-b"), entry("w-during-classify", "n-a"));
    }

    @Test
    void 돌던_Node_가_없을_때_시작한_하위_발화는_어느_Node_에도_안_붙는다() {
        List<Step> steps = List.of(
                step("n-a", "classifyIntent", "completed", 1_000, 2_000),
                step("n-b", "askData", "completed", 3_000, 9_000));
        List<TraceReading.SubRun> subRuns = List.of(
                new TraceReading.SubRun("w-in-gap", T0.plusNanos(2_500_000_000L)),
                new TraceReading.SubRun("w-before-first", T0.plusNanos(500_000_000)),
                new TraceReading.SubRun("w-before-turn", T0.minusSeconds(1)),
                new TraceReading.SubRun("w-after-last", T0.plusSeconds(9).plusNanos(500_000_000)));

        TraceReading reading = TraceReading.of(steps, false, T0, List.of(), List.of(), subRuns);

        // SQL 시도라면 앞서 끝난 Node 나 turn 시작 시각으로 물러서 붙지만, 하위 발화는 물러서지 않는다.
        assertThat(reading.subRunOwners()).isEmpty();
    }

    @Test
    void 같은_Node_의_마지막_호출_앞의_호출은_버린_시도다() {
        List<Step> steps = List.of(
                step("n-a", "sqlAgent - ExecuteSql", "completed", 0, 6_000,
                        call("g2", 2_000), call("g0", 0), call("g1", 1_000)),
                step("n-b", "sqlAgent", "completed", 0, 1_000, call("g9", 0)));

        TraceReading reading = TraceReading.of(steps, false, T0, List.of(), List.of());

        assertThat(reading.discardedCallIds()).containsExactlyInAnyOrder("g0", "g1");
    }

    @Test
    void SQL_시도는_끝난_시각을_품은_Node_의_것이고_병렬이면_늦게_시작한_쪽이_주인이다() {
        List<Step> steps = List.of(
                step("n-a", "schemaLinking", "completed", 0, 5_000),
                step("n-b", "sqlAgent", "completed", 2_000, 8_000));
        List<SqlAttempt> attempts = List.of(
                attempt("SELECT 1", 100L, null, 1_000),
                attempt("SELECT 2", 100L, null, 3_000),
                attempt("SELECT 3", 100L, null, 9_000),
                new SqlAttempt("SELECT 4", null, null, null, null));

        TraceReading reading = TraceReading.of(steps, false, T0, attempts, List.of());

        // 3초는 두 Node 가 겹친다 — 더 늦게 시작한 sqlAgent. 9초는 어느 Node 에도 안 든다 — 그 전에 시작한 마지막 Node.
        // 끝난 시각이 없는 시도는 주인이 없다.
        assertThat(reading.attempts()).extracting(TraceReading.AttemptReading::nodeId)
                .containsExactly("n-a", "n-b", "n-b", null);
        assertThat(reading.attempts()).extracting(TraceReading.AttemptReading::index).containsExactly(1, 2, 3, 4);
    }

    @Test
    void 사용자가_받은_표는_SQL_원문이_같은_시도에_붙고_성공한_마지막_시도가_주인이다() {
        List<SqlAttempt> attempts = List.of(
                attempt("SELECT  a FROM t", null, "timeout", 2_000),
                attempt("select a\nfrom t;", 500L, null, 4_000),
                attempt("SELECT b FROM u", 200L, null, 6_000),
                attempt("select a from t", 500L, null, 7_000));
        List<Item> items = List.of(new Item(1, true, "SELECT a FROM t"),
                new Item(2, true, "SELECT x FROM note_catalog"),
                new Item(3, true, null));

        TraceReading reading = TraceReading.of(
                List.of(step("n-a", "sqlAgent", "completed", 0, 8_000)), false, T0, attempts, items);

        // 같은 문장이 세 번 돌았다 — 실패보다 성공, 같은 급이면 뒤의 시도. 맞는 시도가 없는 항목은 어느 시도에도 안 붙는다.
        assertThat(reading.attempts()).extracting(TraceReading.AttemptReading::receivedItem)
                .containsExactly(null, null, null, 1);
    }

    @Test
    void 오류로_끝난_turn_은_실패한_Node_의_마지막_실패_시도를_짚는다() {
        List<Step> steps = List.of(
                step("n-a", "schemaLinking", "completed", 0, 2_000),
                step("n-b", "sqlAgent", "error", 2_000, 10_000));
        List<SqlAttempt> attempts = List.of(
                attempt("SELECT x", null, "compile", 3_100),
                attempt("SELECT y", 6_000L, "timeout", 9_500));

        TraceReading failed = TraceReading.of(steps, true, T0, attempts, List.of());
        TraceReading ok = TraceReading.of(steps, false, T0, attempts, List.of());

        assertThat(failed.failedAt()).isEqualTo(new TraceReading.FailurePoint("n-b", 2));
        assertThat(ok.failedAt()).isNull();
    }

    @Test
    void 실패한_Node_가_없으면_실패한_시도를_가진_마지막_Node_를_짚고_시도가_없으면_Node_만_짚는다() {
        List<Step> steps = List.of(
                step("n-a", "sqlAgent", "completed", 0, 4_000),
                step("n-b", "respondent", "completed", 4_000, 8_000));

        TraceReading byAttempt = TraceReading.of(steps, true, T0,
                List.of(attempt("SELECT x", null, "compile", 1_000)), List.of());
        TraceReading none = TraceReading.of(steps, true, T0, List.of(), List.of());
        TraceReading nodeOnly = TraceReading.of(
                List.of(step("n-c", "sqlAgent", "error", 0, 1_000)), true, T0, List.of(), List.of());

        assertThat(byAttempt.failedAt()).isEqualTo(new TraceReading.FailurePoint("n-a", 1));
        assertThat(none.failedAt()).isNull();
        assertThat(nodeOnly.failedAt()).isEqualTo(new TraceReading.FailurePoint("n-c", null));
    }

    @Test
    void 답의_표는_문장이_있는_성공_항목_중_행이_나온_마지막이고_없으면_마지막_성공_항목이다() {
        List<Step> steps = List.of(step("n-a", "sqlAgent", "completed", 0, 8_000));

        TraceReading withRows = TraceReading.of(steps, false, T0, List.of(), List.of(
                new Item(1, true, "SELECT a", 3), new Item(2, true, "SELECT b", 5),
                new Item(3, true, "SELECT c", 0), new Item(4, false, "SELECT d", null),
                new Item(5, true, null, 7)));
        TraceReading noRows = TraceReading.of(steps, false, T0, List.of(), List.of(
                new Item(1, true, "SELECT a", 0), new Item(2, true, "SELECT b", null),
                new Item(3, false, "SELECT c", null), new Item(4, true, " ", null)));
        TraceReading nothingOk = TraceReading.of(steps, false, T0, List.of(), List.of(
                new Item(1, false, "SELECT a", null)));

        // 행이 나온 항목이 뒤의 빈 표·실패·문장 없는 항목을 이긴다. 행이 없으면 문장이 있는 마지막 성공 항목이다.
        assertThat(withRows.answerItem()).isEqualTo(2);
        assertThat(noRows.answerItem()).isEqualTo(2);
        assertThat(nothingOk.answerItem()).isNull();
    }

    private static Step step(String id, String name, String status, long from, long to, Call... calls) {
        return new Step(id, name, status, T0.plusNanos(from * 1_000_000), T0.plusNanos(to * 1_000_000), List.of(calls));
    }

    private static Call call(String id, long from) {
        return new Call(id, T0.plusNanos(from * 1_000_000));
    }

    private static SqlAttempt attempt(String sql, Long execMs, String error, long endedMs) {
        return new SqlAttempt(sql, execMs, null, error, T0.plusNanos(endedMs * 1_000_000));
    }
}
