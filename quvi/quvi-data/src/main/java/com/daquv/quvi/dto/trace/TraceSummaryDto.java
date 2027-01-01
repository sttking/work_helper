package com.daquv.quvi.dto.trace;

import java.time.LocalDateTime;

/**
 * 한 시간 창의 건수 요약 — 목록을 거르지 않고 그 위에 얹는다.
 *
 * <p>{@code turns} 가 분모다. 실패 건수만 보면 18건이 1,204건 중 18인지 25건 중 18인지 알 수
 * 없어 같은 숫자가 정반대 상황을 가리킨다.
 *
 * <p>{@code errors} 와 {@code signals} 는 <b>겹친다</b> — 에러로 끝난 턴에도 표식이 붙는다.
 * 그래서 둘을 더하지 않는다: 합은 실제보다 부풀고, 겹침을 빼면 "둘 다인 건" 이 어느 쪽에서도
 * 안 보인다.
 */
public record TraceSummaryDto(
        String since,
        LocalDateTime from,
        long turns,
        long errors,
        long signals) {
}
