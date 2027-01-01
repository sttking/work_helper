package com.daquv.quvi.service.queryguard.gate.similarity;

import com.daquv.quvi.sqlast.dialect.Dialect;

import java.util.List;

/**
 * 판정 모델 하나 — pool 을 받아 색인을 세우고, 질의에 점수를 매긴다.
 *
 * <p>pool 보관 규칙과 계급 해석({@link SimilarityService})은 모델이 바뀌어도 그대로 있는다.
 *
 * <p>오늘 이 seam 을 만족하는 것은 {@code wlknn} 하나다 — 커널을 빠른·느린 실측 이력 위에 돌려
 * <b>권고 판정</b>까지 낸다. 판정을 안 내고 점수만 내는 모델을 다시 들이면 차단 규칙이 게이트로
 * 되돌아오므로, 게이트와 프로브의 판정 순서를 함께 고쳐야 한다.
 *
 * <p>⚠️ <b>모델을 바꾸면 점수 눈금이 바뀐다.</b> 그래서 모델 이름이 {@code model_version} 에
 * 박혀 있다 — 판정 규칙의 상수(유사도 하한·타이 허용오차)와 화면이 견주는 임계가 그 눈금에 결속돼
 * 있어 함께 재보정해야 한다. 눈금이 다른 두 점수를 한 선으로 재면 전부 통과시키거나 전부 막는다.
 */
public interface SimilarityBackend {

    /** {@code model_version} 에 박히는 식별자. 표현이 바뀌면 반드시 함께 바뀐다. */
    String version();

    /**
     * pool 전량 → 이 모델의 색인. 색인의 모양은 모델의 것이다(불투명).
     *
     * <p><b>읽히지 않는 항목은 건너뛰고 build 는 성공한다.</b> 한 건 때문에 갱신 전체를 거부하면
     * 그 연결의 갱신 경로가 막히고, 막힌 동안 낡은 pool 이 계속 판정한다.
     *
     * <p>{@code dialect} 는 그 pool 의 DB Source 의 방언이다. {@link #judge} 는 질의를 이 색인이 받은
     * 방언으로 읽는다 — pool 은 DB Source 를 걸치지 않으므로 질의와 pool 이 늘 한 방언이다.
     */
    SimilarityIndex build(List<SafePoolEntry> entries, Dialect dialect);

    /**
     * 유사도 내림차순 top-k. 판정 근거가 있으면 권고 판정을 함께 싣는다.
     *
     * <p>pool 이 비면 이웃 없이 돌려준다 — 판정 근거가 없다는 사실이지 위험하다는 뜻이 아니다.
     *
     * @throws com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.SqlNotFingerprintableException
     *         이 질의로는 판정 입력을 만들 수 없다. <b>빈 결과로 접지 말 것</b> — 빈 결과는
     *         게이트에서 PASS 로 읽혀, 막아야 할 순간에 통과시킨다.
     */
    SimilarityResult judge(SimilarityIndex index, String physicalSql, int k);
}
