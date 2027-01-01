package com.daquv.quvi.dto.eval;

import com.daquv.quvi.service.sql.access.RequestAttributes;

import lombok.Builder;
import lombok.Data;

@Data
@Builder(toBuilder = true)
public class EvalComparisonOptions {
    private Long versionId;
    private EvalOptions globalEvalSettings;

    /**
     * 이 run 이 직렬 실행인가. 채점에는 안 쓰이고 <b>실패 사유 문구</b>에만 쓰인다 — 병렬 run 의
     * nl2sql 소요는 슬롯 대기까지 포함한 값이라, 그 사실을 안 적으면 Time 축 실패가 모델이 느린
     * 것으로 읽힌다.
     */
    private boolean sequential;

    /**
     * 이 Eval Case 의 Eval Profile 이 정한 Request Attribute (nullable — 실행한 사람의 것으로 돈다). gold 와 pred 가 같은
     * 값으로 셰이핑돼야 채점이 같은 행 공간에 선다. run 공통 옵션을 케이스마다 복제해 싣는다 — 케이스들이 동시에
     * 읽는 공통 객체에 쓰면 옆 케이스의 Profile 로 돈다.
     */
    private RequestAttributes requestAttributes;

    // 글로벌 axis 임계값 (per-test 값이 null일 때 fallback). null이면 검증 스킵.
    private Long globalMaxNl2sqlTimeMs;
    private Long globalMaxSqlExecTimeMs;
    private Integer globalMaxTotalToolCalls;
}
