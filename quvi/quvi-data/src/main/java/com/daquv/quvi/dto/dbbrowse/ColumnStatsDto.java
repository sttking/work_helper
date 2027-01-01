package com.daquv.quvi.dto.dbbrowse;

import java.util.List;
import java.util.Map;

/**
 * 컬럼 필터 팝오버 재료 — 값 종류와 값별 행 수.
 *
 * @param values    행 수 내림차순. 값이 많은 컬럼은 상한에서 끊긴다.
 * @param truncated 상한에 걸려 잘렸는지. true 면 체크박스로 고를 수 없는 값이 남아 있다.
 * @param accessNotices 권한 셰이핑 고지 — {@code AccessNotices} 가 만든 문장 그대로다. 값별 행 수도 권한 범위 안에서 센 것이다
 * @param accessRules   이 집계 문장에 들어간 Access Rule 의 사용자용 사본({@code AccessDisclosure}). 없으면 {@code null}
 */
public record ColumnStatsDto(
        String column,
        List<ValueCount> values,
        boolean truncated,
        boolean accessApplied,
        List<String> accessNotices,
        List<Map<String, Object>> accessRules) {

    public ColumnStatsDto {
        accessNotices = accessNotices == null ? List.of() : List.copyOf(accessNotices);
    }

    /**
     * @param value null 이면 NULL 행 묶음. 값은 방언 CAST 로 문자열화한 것이라 표시 형식이 그리드 셀과
     *              다를 수 있다(예: 타임스탬프 소수점 자리) — 필터 비교는 같은 CAST 를 쓰므로 일치한다.
     */
    public record ValueCount(String value, long count) {
    }
}
