package com.daquv.quvi.dto.trace;

/**
 * <b>지금 실패가 몰리고 있나</b> 의 답. {@code errors} 는 {@code window} 안에서 에러로 끝난 발화 수이고,
 * {@code alerting} 은 그 수가 {@code threshold} 에 닿았는지다.
 */
public record TraceErrorSpikeDto(long errors, boolean alerting, String window, int threshold) {
}
