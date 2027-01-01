package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityBackend;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityIndex;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.Cosine;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.SqlNotFingerprintableException;
import com.daquv.quvi.sqlast.dialect.Dialect;

import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 같은 커널을 <b>빠른 이력과 느린 이력</b> 위에 돌리고, 실측 근거로 권고 판정을 낸다.
 *
 * <p>유사도는 이력의 <b>순위만</b> 매긴다 — 안전 SQL 과의 닮음에서 안전을 유추하지 않는다. 판정은
 * 살아남은 최근접이 어느 계급인가가 정한다({@link GateRules}).
 *
 * <p>지키는 규칙:
 * <ul>
 *   <li><b>느린 계급</b> = 최신 실측이 timeout 이었던 항목. 소요 ms 자체는 읽지 않는다 —
 *       그 연결의 임계에 견주는 것은 이 판정의 일이 아니다.</li>
 *   <li><b>실측이 없으면 빠른 계급</b>이다. 그래서 안전 행만 실린 pool 에서는 판정이 안전 SQL 과의
 *       닮음으로 수렴하고, 느린 행이 등록될 때마다 차단 근거만 늘어난다.</li>
 *   <li><b>이웃은 빠른 계급만</b> 나간다 — 게이트가 "최근접 안전 대안" 으로 보여 주는 것이라
 *       느린 행이 그 자리에 오면 안 된다.</li>
 *   <li><b>pool 이 비면 판정하지 않는다</b>. 이력이 없다는 이유로 막으면, pool 이 도착하기 전에
 *       그 연결이 통째로 막힌다.</li>
 * </ul>
 */
@Slf4j
public final class WlKnnBackend implements SimilarityBackend {

    public static final String VERSION = "wlknn-binary-v2";

    private static final int EVIDENCE_IDS = 5;

    /** 질의는 pool 을 읽은 그 방언으로 읽는다 — 둘이 갈리면 같은 SQL 도 다른 지문이 된다. */
    private record Index(List<GateRules.Item> items, Dialect dialect) implements SimilarityIndex {
        @Override
        public int size() {
            return items.size();
        }
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public SimilarityIndex build(List<SafePoolEntry> entries, Dialect dialect) {
        List<GateRules.Item> items = new ArrayList<>(entries.size());
        for (SafePoolEntry entry : entries) {
            try {
                GateRules.Item item = GateRules.prepare(entry.physicalSql(), dialect,
                        Boolean.TRUE.equals(entry.timedOut()), entry.sqlId());
                if (item.risk.failure() != null) {
                    log.warn("[Query Guard similarity] pool 항목의 위험 서명을 읽지 못해 등급 0 으로 싣는다 (sql_id={}): {}",
                            entry.sqlId(), item.risk.failure().toString());
                }
                items.add(item);
            } catch (SqlNotFingerprintableException e) {
                log.warn("[Query Guard similarity] pool 항목을 색인하지 못했다 (sql_id={}): {}",
                        entry.sqlId(), e.getMessage());
            } catch (RuntimeException e) {
                // 읽히지 않는 SQL 이 아니라 지문·특징 추출의 결함이다 — 스택을 남겨야 원인을 찾는다.
                log.error("[Query Guard similarity] pool 항목을 색인하다 예기치 않게 실패했다 (sql_id={})",
                        entry.sqlId(), e);
            }
        }
        return new Index(items, dialect);
    }

    @Override
    public SimilarityResult judge(SimilarityIndex index, String physicalSql, int k) {
        Index pool = (Index) index;
        GateRules.Item query = GateRules.prepareQuery(physicalSql, pool.dialect());
        List<GateRules.Item> history = pool.items();
        List<GateRules.Scored> ranked = rank(query, history);
        List<Neighbor> neighbors = fastNeighbors(ranked, k);
        if (ranked.isEmpty()) {
            return new SimilarityResult(neighbors, VERSION);
        }

        List<GateRules.Scored> fast = new ArrayList<>();
        List<GateRules.Scored> slow = new ArrayList<>();
        for (GateRules.Scored candidate : ranked) {
            (candidate.item().slow ? slow : fast).add(candidate);
        }
        GateRules.Decision decision = GateRules.decide(query, fast, slow, history);

        SimilarityResult.Evidence evidence = new SimilarityResult.Evidence(
                decision.bestFast() == null ? null : decision.bestFast().sqlId,
                round4(decision.fastSim()),
                decision.bestSlow() == null ? null : decision.bestSlow().sqlId,
                round4(decision.slowSim()),
                decision.v1(), decision.rule(),
                List.copyOf(query.signature),
                firstFew(decision.vetoed()), firstFew(decision.discounted()));

        // REVIEW 는 이진 권고에서 BLOCK 으로 접히고, 3분 판정은 그대로 나간다.
        String verdict = SimilarityResult.VERDICT_REVIEW.equals(decision.verdict3())
                ? SimilarityResult.VERDICT_BLOCK : decision.verdict3();
        return new SimilarityResult(neighbors, VERSION, verdict, decision.verdict3(), evidence);
    }

    /** 유사도 내림차순. 동점은 등록 순서 — {@link GateRules#decide} 가 그 순서를 전제한다. */
    private static List<GateRules.Scored> rank(GateRules.Item query, List<GateRules.Item> history) {
        List<GateRules.Scored> ranked = new ArrayList<>(history.size());
        for (GateRules.Item item : history) {
            ranked.add(new GateRules.Scored(Cosine.of(query.fingerprint, item.fingerprint), item));
        }
        ranked.sort(Comparator.comparingDouble(GateRules.Scored::score).reversed());
        return ranked;
    }

    private static List<Neighbor> fastNeighbors(List<GateRules.Scored> ranked, int k) {
        List<GateRules.Scored> fast = new ArrayList<>();
        for (GateRules.Scored candidate : ranked) {
            if (!candidate.item().slow) {
                fast.add(candidate);
            }
        }
        // 동점은 sql_id 오름차순 — 같은 입력이 언제나 같은 이웃을 내야 판정이 재현되고 감사가 된다.
        fast.sort(Comparator.<GateRules.Scored>comparingDouble(GateRules.Scored::score).reversed()
                .thenComparingLong(candidate -> candidate.item().sqlId));
        List<Neighbor> neighbors = new ArrayList<>(Math.min(k, fast.size()));
        for (int at = 0; at < fast.size() && at < k; at++) {
            GateRules.Scored candidate = fast.get(at);
            neighbors.add(new Neighbor(candidate.item().sqlId, candidate.item().sql, candidate.score()));
        }
        return neighbors;
    }

    private static List<Long> firstFew(List<Long> ids) {
        return ids.size() <= EVIDENCE_IDS ? List.copyOf(ids) : List.copyOf(ids.subList(0, EVIDENCE_IDS));
    }

    private static double round4(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_EVEN).doubleValue();
    }
}
