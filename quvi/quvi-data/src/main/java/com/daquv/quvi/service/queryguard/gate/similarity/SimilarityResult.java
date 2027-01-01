package com.daquv.quvi.service.queryguard.gate.similarity;

import java.util.List;

/**
 * 유사도 판정 출력 계약. ({@link SimilarityService#searchTopK} 반환.)
 *
 * <p>판정은 실측 이력(빠름·느림)의 최근접 계급이 낸 <b>권고</b> {@code verdict} 로 오고 게이트는 그것을
 * 따른다 — 점수 임계는 적용하지 않는다. 판정도 이웃도 없으면(판정측 이력이 비었다) 게이트는 <b>PASS</b>
 * — 근거가 없다는 뜻이지 위험하다는 뜻이 아니다(무판정 ≠ fail-closed).</p>
 *
 * @param neighbors    유사도 내림차순 top-k 이웃(비었을 수 있음 = Undecidable). 첫 원소가 top-1.
 *                     FAST 계급만 실린다(최근접 안전 대안).
 * @param modelVersion 판정을 낸 모델 식별자(경계 관측·재현용). 점수 눈금이 이 값에 결속된다.
 * @param verdict      이진 권고 {@code "PASS"|"BLOCK"}(REVIEW 는 BLOCK 으로 접힘). 판정 근거가 없으면 null.
 * @param verdict3     3분 판정 {@code "PASS"|"REVIEW"|"BLOCK"}. 판정 근거가 없으면 null.
 * @param evidence     그렇게 말한 근거. 판정 근거가 없으면 null.
 */
public record SimilarityResult(List<Neighbor> neighbors, String modelVersion,
                               String verdict, String verdict3, Evidence evidence) {

    /** {@code verdict}·{@code verdict3} 의 wire 값. 게이트가 기록하는 최종 판정 어휘와는 별개다. */
    public static final String VERDICT_PASS = "PASS";
    public static final String VERDICT_REVIEW = "REVIEW";
    public static final String VERDICT_BLOCK = "BLOCK";

    public SimilarityResult(List<Neighbor> neighbors, String modelVersion) {
        this(neighbors, modelVersion, null, null, null);
    }

    /** 비교 대상 없음/Undecidable — 게이트가 PASS 로 해석. */
    public static SimilarityResult empty(String modelVersion) {
        return new SimilarityResult(List.of(), modelVersion);
    }

    public boolean isEmpty() {
        return neighbors == null || neighbors.isEmpty();
    }

    /** top-1 이웃(없으면 null). 판정 행의 {@code top_score} 가 되는 값. */
    public Neighbor top() {
        return isEmpty() ? null : neighbors.get(0);
    }

    /** 판정측이 권고 판정을 실어 왔나 — 없다 = 판정측 이력이 비어 판정할 재료가 없었다. */
    public boolean hasVerdict() {
        return verdict != null;
    }

    /** 권고 BLOCK 이 근거 없음(익숙한 이웃 없음)을 접은 것인가 — 최소 건수 가드가 걸리는 유일한 BLOCK. */
    public boolean isFoldedReview() {
        return VERDICT_BLOCK.equals(verdict) && VERDICT_REVIEW.equals(verdict3);
    }

    /**
     * 판정 근거로 실어 오는 것 — 계급별 최근접 이웃과 그 판정을 옮긴 규칙. sims 는 4 dp 반올림,
     * {@code vetoed}/{@code discounted} 는 최대 5개 id.
     *
     * @param bestFastId  살아남은 FAST 최근접의 sql_id(없으면 null)
     * @param bestFastSim 그 유사도(없으면 0)
     * @param bestSlowId  살아남은 SLOW 최근접의 sql_id(없으면 null)
     * @param bestSlowSim 그 유사도(없으면 0)
     * @param v1          필터 전 원 판정 — {@code v1 != verdict3} 인 행은 {@code rule} 이 판정을 옮긴 것
     * @param rule        판정을 옮긴 텍스트 필터명(없으면 null)
     * @param signature   질의의 형태 서명 토큰
     * @param vetoed      느린 증거에서 제외된 이웃 id
     * @param discounted  가중치가 깎인 이웃 id
     */
    public record Evidence(Long bestFastId, double bestFastSim, Long bestSlowId, double bestSlowSim,
                           String v1, String rule, List<String> signature,
                           List<Long> vetoed, List<Long> discounted) {
    }
}
