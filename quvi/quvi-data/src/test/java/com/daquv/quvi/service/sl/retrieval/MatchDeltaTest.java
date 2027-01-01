package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchItem;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader.GoldSqlFacts;
import com.daquv.quvi.util.Hashes;

/**
 * Purpose: invariant — <b>델타 캐시가 재사용하는 매칭은 전부 지금의 gold 전량에 대해 평가된 것이다.</b>
 *
 * <p>어긴 결과는 예외가 아니라 라벨 결손이고, 결손은 검색 품질 저하로만 보여 조용히 남는다. 여기서
 * 잠그는 주장:
 * <ol>
 *   <li>저장 시점에 후보가 아니었던 body 는 다음 빌드에서 캐시된 것이 아니라 새 body 다 — 그 사이 바뀐
 *       gold 에 대해 평가되지 않았기 때문이다.</li>
 *   <li>gold 가 바뀐 test 와 처음 보는 test 는 다시 물을 대상이고, 캐시는 그 test 의 매칭도 사실도 내지
 *       않는다.</li>
 *   <li>재사용의 키는 body 다 — 같은 body 가 다른 expressionId 로 와도 캐시가 걸리고, 매칭은 새 id 로 나간다.</li>
 *   <li>캐시는 이번 빌드에 없는 test(다른 Version 의 복사본, 지운 Eval Case)의 매칭도 사실도 내지 않고, 그래서
 *       그런 test 는 다음 빌드로 넘어가지 않는다.</li>
 *   <li>재사용 매칭은 계획과 같은 캐시 상태에서 함께 나온다 — 계획 뒤 다른 빌드의 store 가 "캐시됨" 으로 계획된
 *       body 의 매칭을 지울 수 없다.</li>
 * </ol>
 */
class MatchDeltaTest {

    private static ExpressionCandidate expr(long id, String body) {
        return new ExpressionCandidate(id, body);
    }

    private static MatchExpressionsBatchItem test(long id, String sql) {
        return new MatchExpressionsBatchItem(id, sql);
    }

    private static Map<Long, String> hashes(List<MatchExpressionsBatchItem> items) {
        Map<Long, String> out = new HashMap<>();
        for (MatchExpressionsBatchItem i : items) {
            out.put(i.id(), Hashes.sha256Hex(i.sql()));
        }
        return out;
    }

    private static GoldSqlFacts facts(String table) {
        return new GoldSqlFacts(List.of(table), null);
    }

    @Test
    @DisplayName("저장 때 후보에서 빠졌던 body 는 다시 돌아와도 새 body 로 계획된다")
    void bodyDroppedAtStoreIsFreshAgain() {
        MatchDelta delta = new MatchDelta();
        ExpressionCandidate a = expr(1, "SUM(amt)");
        ExpressionCandidate b = expr(2, "COUNT(id)");
        List<MatchExpressionsBatchItem> gold1 = List.of(test(10, "SELECT SUM(amt) FROM t"));

        delta.store(List.of(a, b), Map.of(10L, Set.of(1L)), Map.of(10L, facts("t")), Set.of(), hashes(gold1));
        // b 가 빠진 빌드 — 이 사이 gold 가 바뀌어도 b 는 그 gold 에 대해 평가되지 않는다.
        List<MatchExpressionsBatchItem> gold2 = List.of(test(10, "SELECT COUNT(id) FROM t"));
        delta.store(List.of(a), Map.of(10L, Set.of()), Map.of(10L, facts("t")), Set.of(), hashes(gold2));

        MatchDelta.Plan plan = delta.plan(List.of(a, b), gold2, hashes(gold2));

        assertThat(plan.cachedBodies()).containsExactly(a);
        assertThat(plan.newBodies()).containsExactly(b);
        assertThat(plan.staleTests()).isEmpty();
    }

    @Test
    @DisplayName("gold 가 바뀐 test 와 새 test 는 stale 이고, 캐시는 그 test 의 매칭·사실을 내지 않는다")
    void changedOrNewGoldIsStaleAndNotFilledFromCache() {
        MatchDelta delta = new MatchDelta();
        ExpressionCandidate a = expr(1, "SUM(amt)");
        List<MatchExpressionsBatchItem> before = List.of(
                test(10, "SELECT SUM(amt) FROM t"),
                test(11, "SELECT SUM(amt) FROM u"));
        delta.store(List.of(a), Map.of(10L, Set.of(1L), 11L, Set.of(1L)),
                Map.of(10L, facts("t"), 11L, facts("u")), Set.of(), hashes(before));

        List<MatchExpressionsBatchItem> after = List.of(
                test(10, "SELECT SUM(amt) FROM t"),
                test(11, "SELECT MAX(amt) FROM u"),
                test(12, "SELECT SUM(amt) FROM v"));
        MatchDelta.Plan plan = delta.plan(List.of(a), after, hashes(after));

        assertThat(plan.newBodies()).isEmpty();
        assertThat(plan.staleTests()).extracting(MatchExpressionsBatchItem::id).containsExactly(11L, 12L);

        assertThat(plan.cachedMatches()).containsOnlyKeys(10L);
        assertThat(plan.cachedMatches().get(10L)).containsExactly(1L);
        assertThat(plan.cachedFacts()).containsOnlyKeys(10L);
    }

    @Test
    @DisplayName("같은 body 가 다른 expressionId 로 오면 캐시가 걸리고 매칭과 파싱 실패는 새 id 로 나간다")
    void reuseIsKeyedByBodyNotId() {
        MatchDelta delta = new MatchDelta();
        List<MatchExpressionsBatchItem> gold = List.of(test(10, "SELECT SUM(amt) FROM t"));
        delta.store(List.of(expr(1, "SUM(amt)"), expr(2, "BROKEN(")),
                Map.of(10L, Set.of(1L)), Map.of(10L, facts("t")), Set.of(2L), hashes(gold));

        ExpressionCandidate renumbered = expr(101, "SUM(amt)");
        ExpressionCandidate renumberedBroken = expr(102, "BROKEN(");
        MatchDelta.Plan plan = delta.plan(List.of(renumbered, renumberedBroken), gold, hashes(gold));
        assertThat(plan.newBodies()).isEmpty();
        assertThat(plan.cachedBodies()).containsExactly(renumbered, renumberedBroken);
        assertThat(plan.cachedMatches().get(10L)).containsExactly(101L);
        assertThat(plan.cachedSkipped()).containsExactly(102L);
    }

    @Test
    @DisplayName("이번 빌드에 없는 test 는 캐시에서 나오지 않고 다음 빌드로 넘어가지도 않는다")
    void testsOutsideCurrentBuildAreNotFilledNorCarried() {
        MatchDelta delta = new MatchDelta();
        ExpressionCandidate a = expr(1, "SUM(amt)");
        // 앞선 빌드 — 다른 Version 의 Eval Case 20 이 같은 body 에 걸렸다.
        List<MatchExpressionsBatchItem> other = List.of(test(20, "SELECT SUM(amt) FROM t"));
        delta.store(List.of(a), Map.of(20L, Set.of(1L)), Map.of(20L, facts("t")), Set.of(), hashes(other));

        List<MatchExpressionsBatchItem> current = List.of(test(10, "SELECT SUM(amt) FROM t"));
        MatchDelta.Plan plan = delta.plan(List.of(a), current, hashes(current));
        Map<Long, Set<Long>> expected = plan.cachedMatches();
        Map<Long, GoldSqlFacts> goldFacts = plan.cachedFacts();

        assertThat(expected).doesNotContainKey(20L);
        assertThat(goldFacts).doesNotContainKey(20L);

        // test 10 의 다시 물은 결과로 저장한 뒤의 빌드에도 20 은 없다.
        expected.put(10L, Set.of(1L));
        goldFacts.put(10L, facts("t"));
        delta.store(List.of(a), expected, goldFacts, Set.of(), hashes(current));
        MatchDelta.Plan next = delta.plan(List.of(a), current, hashes(current));

        assertThat(next.cachedMatches()).containsOnlyKeys(10L);
        assertThat(next.cachedFacts()).containsOnlyKeys(10L);
    }

    @Test
    @DisplayName("계획에 실린 재사용 매칭은 계획 뒤 다른 빌드가 store 해도 사라지지 않는다")
    void cachedMatchesTravelWithThePlan() {
        MatchDelta delta = new MatchDelta();
        ExpressionCandidate a = expr(1, "SUM(amt)");
        List<MatchExpressionsBatchItem> gold = List.of(test(10, "SELECT SUM(amt) FROM t"));
        delta.store(List.of(a), Map.of(10L, Set.of(1L)), Map.of(10L, facts("t")), Set.of(), hashes(gold));

        MatchDelta.Plan plan = delta.plan(List.of(a), gold, hashes(gold));
        // 다른 Version 의 빌드가 계획과 분석 사이에 끼어 제 후보·제 test 로 캐시를 덮는다.
        ExpressionCandidate other = expr(3, "COUNT(id)");
        List<MatchExpressionsBatchItem> otherGold = List.of(test(20, "SELECT COUNT(id) FROM u"));
        delta.store(List.of(other), Map.of(20L, Set.of(3L)), Map.of(20L, facts("u")), Set.of(), hashes(otherGold));

        // "캐시됨" 으로 계획된 body 는 다시 분석되지 않으니, 그 매칭은 계획과 함께 받은 것이어야 한다.
        assertThat(plan.cachedBodies()).containsExactly(a);
        assertThat(plan.staleTests()).isEmpty();
        assertThat(plan.cachedMatches()).containsOnlyKeys(10L);
        assertThat(plan.cachedMatches().get(10L)).containsExactly(1L);
        assertThat(plan.cachedFacts()).containsOnlyKeys(10L);
    }

    @Test
    @DisplayName("invalidate 뒤에는 모든 body 가 새 body, 모든 test 가 stale 이다")
    void invalidateForgetsBothAxes() {
        MatchDelta delta = new MatchDelta();
        ExpressionCandidate a = expr(1, "SUM(amt)");
        List<MatchExpressionsBatchItem> gold = List.of(test(10, "SELECT SUM(amt) FROM t"));
        delta.store(List.of(a), Map.of(10L, Set.of(1L)), Map.of(10L, facts("t")), Set.of(), hashes(gold));

        delta.invalidate();
        MatchDelta.Plan plan = delta.plan(List.of(a), gold, hashes(gold));

        assertThat(plan.newBodies()).containsExactly(a);
        assertThat(plan.cachedBodies()).isEmpty();
        assertThat(plan.staleTests()).extracting(MatchExpressionsBatchItem::id).containsExactly(10L);
    }
}
