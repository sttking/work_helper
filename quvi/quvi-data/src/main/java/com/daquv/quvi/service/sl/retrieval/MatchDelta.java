package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchItem;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader.GoldSqlFacts;
import com.daquv.quvi.util.Hashes;

/**
 * body ↔ gold SQL 매칭 결과의 재사용 캐시. 지문 캐시({@code buildByFingerprint})가 "입력이 통째로
 * 같을 때"만 걸리는 것과 달리, 이쪽은 <b>바뀐 부분만</b> 다시 분석한다.
 *
 * <p>근거는 매칭이 {@code (body, gold SQL)} 의 순수 함수라는 것이다 — body 가 그대로면 그 body 의
 * 매칭 결과도 그대로다. merge 는 보통 expression 을 몇 개만 바꾸는데, 지금은 그때마다 전량
 * (1,008 test × 341 body) 을 다시 계산한다.
 *
 * <p>두 축을 <b>따로</b> 무효화하는 것이 요점이다. gold 집합 지문을 캐시 <i>키</i> 에 넣으면 gold
 * 하나만 고쳐도 전 body 가 무효가 되어 캐시가 매번 빗나간다. 그래서 body 별 결과와 test 별 gold
 * 지문을 따로 들고, 다시 물어볼 것을 두 직사각형의 합집합으로 잡는다:
 * <pre>
 *   (새 body) × (전체 test)   ∪   (캐시된 body) × (gold 가 바뀐 test)
 * </pre>
 *
 * <p>⚠️ 계약: 캐시에 남은 body 는 <b>전부</b> {@code goldHashByEvalCaseId} 의 test 전량에 대해 평가된
 * 상태여야 한다. 그래서 저장할 때 현재 후보에 없는 body 는 버린다 — 남겨 두면 다음 빌드에서 새
 * gold 에 대해 평가되지 않은 채 재사용되어 라벨이 조용히 결손된다.
 */
final class MatchDelta {
    private final Map<String, Set<Long>> matchedTestsByBody = new HashMap<>();
    private final Map<String, Boolean> skippedByBody = new HashMap<>();
    private final Map<Long, String> goldHashByEvalCaseId = new HashMap<>();
    private final Map<Long, GoldSqlFacts> factsByEvalCaseId = new HashMap<>();

    /**
     * 이번 빌드에서 다시 분석해야 하는 범위와, 그 범위를 정한 같은 캐시 상태에서 꺼낸 재사용 매칭 —
     * (캐시된 body) × (이번 빌드의 test 중 gold 가 안 바뀐 test). {@code cachedMatches}·{@code cachedFacts}·
     * {@code cachedSkipped} 는 이 호출이 새로 만든 가변 컬렉션이라 호출자가 그대로 채워 써도 된다.
     */
    record Plan(List<ExpressionCandidate> newBodies,
                List<ExpressionCandidate> cachedBodies,
                List<MatchExpressionsBatchItem> staleTests,
                Map<Long, Set<Long>> cachedMatches,
                Map<Long, GoldSqlFacts> cachedFacts,
                List<Long> cachedSkipped) {}

    // ⚠️ 계획과 재사용 매칭을 따로 잠그지 말 것 — 캐시는 loader 하나에 하나라 다른 Version 의 빌드가 동시에
    // store 할 수 있고, store 는 제 후보에 없는 body 를 버린다. 그 사이에 끼면 "캐시됨" 으로 계획된 body 의
    // 매칭이 사라지는데 다시 분석되지도 않아, 실패 chunk 없이 라벨이 빠진 빌드가 완전한 것으로 남는다.
    /** {@code goldHashes} 는 {@code items} 의 모든 id 를 키로 가져야 한다. */
    synchronized Plan plan(List<ExpressionCandidate> candidates,
                           List<MatchExpressionsBatchItem> items,
                           Map<Long, String> goldHashes) {
        List<ExpressionCandidate> fresh = new ArrayList<>();
        List<ExpressionCandidate> cached = new ArrayList<>();
        for (ExpressionCandidate c : candidates) {
            if (matchedTestsByBody.containsKey(bodyKey(c.expr()))) cached.add(c);
            else fresh.add(c);
        }
        List<MatchExpressionsBatchItem> stale = new ArrayList<>();
        Set<Long> currentEvalCaseIds = new HashSet<>(items.size() * 2);
        Set<Long> staleEvalCaseIds = new HashSet<>();
        for (MatchExpressionsBatchItem i : items) {
            currentEvalCaseIds.add(i.id());
            if (!goldHashes.get(i.id()).equals(goldHashByEvalCaseId.get(i.id()))) {
                stale.add(i);
                staleEvalCaseIds.add(i.id());
            }
        }

        // 캐시는 다른 Version·Universe 의 빌드가 남긴 test 도 들고 있다 (Branch 는 Eval Case 를 새 id 로
        // 복사한다). 이번 빌드에 없는 test 를 내보내면 store 가 그걸 다시 담아 다음 빌드로 끝없이 물려준다
        // — 현재 test 로만 거른다.
        Map<Long, Set<Long>> matches = new HashMap<>(items.size());
        Map<Long, GoldSqlFacts> facts = new HashMap<>(items.size());
        List<Long> skipped = new ArrayList<>();
        for (ExpressionCandidate c : cached) {
            String key = bodyKey(c.expr());
            if (Boolean.TRUE.equals(skippedByBody.get(key))) skipped.add(c.id());
            for (Long evalCaseId : matchedTestsByBody.get(key)) {
                if (!currentEvalCaseIds.contains(evalCaseId) || staleEvalCaseIds.contains(evalCaseId)) continue;
                matches.computeIfAbsent(evalCaseId, k -> new LinkedHashSet<>()).add(c.id());
            }
        }
        for (Map.Entry<Long, GoldSqlFacts> e : factsByEvalCaseId.entrySet()) {
            if (!currentEvalCaseIds.contains(e.getKey()) || staleEvalCaseIds.contains(e.getKey())) continue;
            facts.put(e.getKey(), e.getValue());
        }
        return new Plan(fresh, cached, stale, matches, facts, skipped);
    }

    /**
     * 이번 빌드 결과를 캐시로 확정한다. 현재 후보에 없는 body 는 버린다(위 계약).
     * 결손이 있는 빌드(일부 chunk 실패)로는 부르지 말 것 — 결손이 "계산 끝난 것" 으로 재사용된다.
     */
    synchronized void store(List<ExpressionCandidate> candidates,
                            Map<Long, Set<Long>> expectedByEvalCaseId,
                            Map<Long, GoldSqlFacts> facts,
                            Set<Long> skippedIds,
                            Map<Long, String> goldHashes) {
        Map<String, Set<Long>> nextMatches = new HashMap<>();
        Map<String, Boolean> nextSkipped = new HashMap<>();
        for (ExpressionCandidate c : candidates) {
            String key = bodyKey(c.expr());
            nextMatches.computeIfAbsent(key, k -> new HashSet<>());
            if (skippedIds.contains(c.id())) nextSkipped.put(key, Boolean.TRUE);
        }
        Map<Long, String> keyByExprId = new HashMap<>(candidates.size() * 2);
        for (ExpressionCandidate c : candidates) {
            keyByExprId.put(c.id(), bodyKey(c.expr()));
        }
        for (Map.Entry<Long, Set<Long>> e : expectedByEvalCaseId.entrySet()) {
            for (Long exprId : e.getValue()) {
                String key = keyByExprId.get(exprId);
                if (key != null) nextMatches.get(key).add(e.getKey());
            }
        }
        matchedTestsByBody.clear();
        matchedTestsByBody.putAll(nextMatches);
        skippedByBody.clear();
        skippedByBody.putAll(nextSkipped);
        goldHashByEvalCaseId.clear();
        goldHashByEvalCaseId.putAll(goldHashes);
        factsByEvalCaseId.clear();
        factsByEvalCaseId.putAll(facts);
    }

    synchronized void invalidate() {
        matchedTestsByBody.clear();
        skippedByBody.clear();
        goldHashByEvalCaseId.clear();
        factsByEvalCaseId.clear();
    }

    /** 매칭 결과를 결정하는 것은 body 문자열뿐이다 — id 가 달라도 body 가 같으면 결과가 같다. */
    private static String bodyKey(String body) {
        return Hashes.sha256Hex(body == null ? "" : body);
    }
}
