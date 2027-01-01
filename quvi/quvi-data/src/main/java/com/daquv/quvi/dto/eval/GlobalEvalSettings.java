package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 케이스가 값을 비웠을 때 실제로 적용되는 전역 폴백값 한 벌.
 *
 * <p>계약: 결과비교 4항목은 <b>never null</b>(Setting 이 비면 run 경로가 씌우는 기본값이 들어온다),
 * 성능 임계값 3항목은 <b>nullable</b>이고 null 은 "임계 없음"이라 그대로 내보낸다. 두 그룹의
 * null 의미가 다르므로 화면이 같은 규칙으로 그리면 안 된다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GlobalEvalSettings {
    private Double tolerance;
    private Boolean ignoreRowOrder;
    private Boolean ignoreColumnOrder;
    private Boolean allowExtraColumn;
    /** 제품 기본값이 없어 null 일 수 있다 — null 은 "Range 로 남는다" 이다. */
    private Boolean allowWiderRange;
    /** 제품 기본값이 없어 null 일 수 있다 — null 은 제품 기본(끔)이다. */
    private Boolean codeLabelEquivalent;
    private Long maxNl2sqlTimeMs;
    private Long maxSqlExecTimeMs;
    private Integer maxTotalToolCalls;
}
