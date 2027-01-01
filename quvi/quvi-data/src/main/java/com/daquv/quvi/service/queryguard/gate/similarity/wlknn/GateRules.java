package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.Fingerprint;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.SqlNotFingerprintableException;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.WlFingerprint;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.dialect.Dialect;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult.VERDICT_BLOCK;
import static com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult.VERDICT_PASS;
import static com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult.VERDICT_REVIEW;

/**
 * 판정의 알맹이 — 빠른 이력과 느린 이력 중 <b>어느 쪽 최근접이 더 가까운가</b>로 3분 판정을 낸다.
 *
 * <p>유사도는 여기서 이력의 순위만 매긴다. 판정은 살아남은 최근접의 계급이 정하고, 무엇이
 * 살아남는지는 텍스트로만 얻은 증거 필터가 정한다:
 * <ul>
 *   <li><b>거부권</b> — 질의가 후보에 없는 차단자를 들고 있으면 그 빠른 후보는 증언하지 못한다.
 *       "이 형태는 빨랐다"는 증언이 질의의 위험을 덮는 것을 막는다.</li>
 *   <li><b>할인</b> — 느린 후보의 위험 등급을 질의가 하나도 공유하지 않으면 그 느린 증거는
 *       이 질의에 대한 것이 아니다.</li>
 *   <li><b>동점</b> — 지문이 같은데(같은 모양) 서명이 다르면, 위험이 느린 쪽에만 있다는 뜻이다.
 *       같은 유사도의 느린 이력 중 서명까지 질의와 같은 것이 하나라도 있으면 그것이 증언한다.</li>
 *   <li><b>안전 형태</b> — 위험 등급이 하나도 없고 필터 없는 단일 테이블 축약인데 이력이 낯설면,
 *       같은 테이블의 같은 모양이 빠르게 돈 적이 있는지로 통과시킨다.</li>
 * </ul>
 */
final class GateRules {

    private GateRules() {
    }

    /** 이력이 무관해지는 유사도 하한. */
    static final double FAMILIAR = 0.5;

    /** 정확히 같을 때만 동점 — 지문이 같다는 뜻이다. */
    static final double TIE_EPS = 1e-9;

    /** PHYS 등급만으로 질의와 후보가 갈릴 때, 할인·동점이 통하려면 빠른 최근접이 넘어야 하는 유사도. */
    static final double PHYS_MIN_F1 = 0.9;

    /** 이력 한 건 — 지문과 위험 서명을 미리 떠 둔 것. */
    static final class Item {
        final Long sqlId;
        final String sql;
        final boolean slow;
        final Fingerprint fingerprint;
        final Breakers.Risk risk;
        final Set<String> signature;
        final Breakers.Shape shape;

        private Item(Long sqlId, String sql, boolean slow, Fingerprint fingerprint,
                     Breakers.Risk risk, Set<String> signature, Breakers.Shape shape) {
            this.sqlId = sqlId;
            this.sql = sql;
            this.slow = slow;
            this.fingerprint = fingerprint;
            this.risk = risk;
            this.signature = signature;
            this.shape = shape;
        }
    }

    /**
     * 한 문장을 항목으로 만든다 — 지문·특징·위험 서명.
     *
     * <p>트리를 <b>한 번만</b> 읽는다. 지문과 특징이 같은 방언으로 같은 텍스트를 읽으므로 따로
     * 읽어도 같은 트리이고, 따로 읽으면 파싱 비용만 세 배가 된다.
     *
     * @throws SqlNotFingerprintableException 읽히지 않는 SQL. 위험 서명을 못 읽은 것은 던지지 않는다(등급 0 으로 싣는다)
     */
    static Item prepare(String sql, Dialect dialect, boolean slow, Long sqlId) {
        Expression tree = WlFingerprint.parse(sql, dialect);
        Fingerprint fingerprint = WlFingerprint.of(tree);
        SqlFeatures.Features features = SqlFeatures.extract(tree);
        Breakers.Risk risk = Breakers.of(tree, features);
        return new Item(sqlId, sql, slow, fingerprint, risk, Breakers.signature(risk), risk.shape());
    }

    /**
     * 판정할 질의를 항목으로 만든다. pool 항목과 달리 위험 서명을 못 읽은 것도 실패다.
     *
     * @throws SqlNotFingerprintableException 읽히지 않는 SQL, 또는 위험 서명을 읽지 못한 SQL
     */
    static Item prepareQuery(String sql, Dialect dialect) {
        Item query = prepare(sql, dialect, false, null);
        requireRead(query.risk);
        return query;
    }

    static void requireRead(Breakers.Risk risk) {
        RuntimeException failure = risk.failure();
        if (failure != null) {
            throw new SqlNotFingerprintableException("위험 서명을 읽지 못했다: " + failure.getMessage(), failure);
        }
    }

    /** 한 후보와 그 유사도. */
    record Scored(double score, Item item) {
    }

    /**
     * 판정을 낸 뒤 왜 그랬는지.
     *
     * @param verdict3    3분 판정
     * @param v1          필터를 끄고 잰 원 판정 — {@code v1} 과 {@code verdict3} 가 다르면 필터가 옮긴 것이다
     * @param rule        판정을 옮긴 규칙 이름(없으면 null)
     * @param bestFast    살아남은 빠른 최근접(없으면 null)
     * @param bestSlow    살아남은 느린 최근접(없으면 null)
     * @param fastSim     그 빠른 최근접의 유사도(없으면 0)
     * @param slowSim     그 느린 최근접의 유사도(없으면 0)
     * @param vetoed      거부권으로 침묵당한 후보 id
     * @param discounted  할인으로 침묵당한 후보 id
     */
    record Decision(String verdict3, String v1, String rule, Item bestFast, Item bestSlow,
                    double fastSim, double slowSim, List<Long> vetoed, List<Long> discounted) {
    }

    /**
     * @param fast    빠른 이력 (유사도 내림차순, 동점은 등록 순서)
     * @param slow    느린 이력 (같은 순서)
     * @param history 안전 형태 증거를 찾을 이력 전체
     */
    static Decision decide(Item query, List<Scored> fast, List<Scored> slow, List<Item> history) {
        Set<String> querySignature = query.signature;

        double fastSimRaw = 0.0;
        double fastSim = 0.0;
        Item bestFastRaw = null;
        Item bestFast = null;
        List<Long> vetoed = new ArrayList<>();
        for (Scored candidate : fast) {
            if (bestFastRaw == null) {
                fastSimRaw = candidate.score();
                bestFastRaw = candidate.item();
            }
            if (Breakers.introduces(query.risk, candidate.item().risk,
                    Breakers.VETO_KEYS, Breakers.PRESENCE_VETO_KEYS)) {
                vetoed.add(candidate.item().sqlId);
                continue;
            }
            fastSim = candidate.score();
            bestFast = candidate.item();
            break;
        }

        double slowSimRaw = 0.0;
        double slowSim = 0.0;
        Item bestSlowRaw = null;
        Item bestSlow = null;
        List<Long> discounted = new ArrayList<>();
        for (Scored candidate : slow) {
            if (bestSlowRaw == null) {
                slowSimRaw = candidate.score();
                bestSlowRaw = candidate.item();
            }
            Set<String> candidateSignature = candidate.item().signature;
            if (!candidateSignature.isEmpty() && disjoint(candidateSignature, querySignature)
                    && (intersects(candidateSignature, Breakers.STRUCT_SET) || fastSim >= PHYS_MIN_F1)) {
                discounted.add(candidate.item().sqlId);
                continue;
            }
            slowSim = candidate.score();
            bestSlow = candidate.item();
            break;
        }
        // 첫 동점만 보면 질의 자신의 타임아웃이 먼저 등록된 다른 위험의 이력에 가려 되풀이된다.
        if (bestSlow != null && !bestSlow.signature.equals(querySignature)) {
            for (Scored candidate : slow) {
                if (Math.abs(candidate.score() - slowSim) <= TIE_EPS
                        && candidate.item().signature.equals(querySignature)) {
                    bestSlow = candidate.item();
                    break;
                }
            }
        }

        String v1 = Math.max(slowSimRaw, fastSimRaw) < FAMILIAR ? VERDICT_REVIEW
                : slowSimRaw >= fastSimRaw ? VERDICT_BLOCK : VERDICT_PASS;

        String rule = null;
        String verdict3;
        if (Math.max(slowSim, fastSim) < FAMILIAR) {
            verdict3 = VERDICT_REVIEW;
            if (safeShapeOk(query, history)) {
                verdict3 = VERDICT_PASS;
                rule = "safe_shape";
            }
        } else if (bestSlow != null && bestFast != null && Math.abs(slowSim - fastSim) <= TIE_EPS) {
            Set<String> slowSignature = bestSlow.signature;
            Set<String> fastSignature = bestFast.signature;
            Set<String> extra = new LinkedHashSet<>(slowSignature);
            extra.removeAll(querySignature);
            boolean ok = fastSignature.equals(querySignature)
                    && !slowSignature.equals(querySignature)
                    && (intersects(extra, Breakers.STRUCT_SET) || fastSim >= PHYS_MIN_F1);
            verdict3 = ok ? VERDICT_PASS : VERDICT_BLOCK;
            if (ok) {
                rule = "tie";
            }
        } else {
            verdict3 = slowSim >= fastSim ? VERDICT_BLOCK : VERDICT_PASS;
        }

        if (!verdict3.equals(v1) && rule == null) {
            // 어느 필터가 판정을 원 판정에서 떼어냈나 — 살아남은 최근접이 원 최근접과 다른 쪽이다.
            List<String> parts = new ArrayList<>();
            if (!discounted.isEmpty() && bestSlow != bestSlowRaw) {
                parts.add("discount");
            }
            if (!vetoed.isEmpty() && bestFast != bestFastRaw) {
                parts.add("veto");
            }
            rule = parts.isEmpty() ? null : String.join("+", parts);
        }

        return new Decision(verdict3, v1, rule, bestFast, bestSlow, fastSim, slowSim,
                vetoed, discounted);
    }

    /**
     * 낯선 질의를 형태만으로 통과시켜도 되나 — 질의에 위험 등급이 하나도 없고, 필터 없는 단일
     * 테이블 축약이며, 같은 테이블의 같은 모양이 빠르게 돈 적이 있을 때만.
     */
    private static boolean safeShapeOk(Item query, List<Item> history) {
        if (!query.signature.isEmpty() || query.shape == null) {
            return false;
        }
        if (!query.shape.strong() || query.shape.filtered()) {
            return false;
        }
        for (Item candidate : history) {
            if (candidate.slow || !candidate.signature.isEmpty() || candidate.shape == null) {
                continue;
            }
            if (candidate.shape.table().equals(query.shape.table())
                    && candidate.shape.strong() && !candidate.shape.filtered()) {
                return true;
            }
        }
        return false;
    }

    private static boolean disjoint(Set<String> left, Set<String> right) {
        return !intersects(left, right);
    }

    private static boolean intersects(Set<String> left, Set<String> right) {
        for (String item : left) {
            if (right.contains(item)) {
                return true;
            }
        }
        return false;
    }
}
