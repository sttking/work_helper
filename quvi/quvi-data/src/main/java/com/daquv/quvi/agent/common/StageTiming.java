package com.daquv.quvi.agent.common;

/**
 * 앱 내부 처리 구간 1종의 누적 소요시간 — <b>진단 전용</b>이라 어떤 판정에도 읽히지 않는다.
 *
 * <p>구간은 <b>서로 겹치지 않게</b> 잡는다. 겹치면 합이 부풀어 "어디가 느린가" 를 되레 가린다
 * (예: retrieval 은 프롬프트 조립 <i>안에서</i> 도므로 따로 재지 않고 {@link #PROMPT_BUILD} 에 포함).
 */
public record StageTiming(String name, long calls, long totalMs) {

    /** LLM 호출 직전 프롬프트 조립 — Semantic Layer 카탈로그 생성과 retrieval 이 여기 들어 있다. */
    public static final String PROMPT_BUILD = "promptBuild";

    /** SQL 파싱·rewrite·문법 검사 (in-JVM). */
    public static final String SQL_ANALYZE = "sqlAnalyze";

    /** 실행 결과 가공 — 역방향 Code Mapping, Column Label resolve, 절별 분해 라벨링. */
    public static final String RESULT_POSTPROCESS = "resultPostprocess";

    /** 최종 결과를 text_store 로 분할 저장. 행이 많으면 여기만 수 초가 되기도 한다. */
    public static final String RESULT_PERSIST = "resultPersist";
}
