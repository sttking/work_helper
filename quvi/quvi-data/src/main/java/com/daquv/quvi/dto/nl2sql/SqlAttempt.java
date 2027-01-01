package com.daquv.quvi.dto.nl2sql;

import java.time.LocalDateTime;

/**
 * ExecuteSql 도구 호출 1회의 기록 — <b>진단 전용</b>이다. 어떤 실행 판정에도 읽히지 않는다.
 *
 * <p>{@code execTimeMs} 는 실행이 실제로 일어난 시도만 채워진다 — compile/게이트 차단·
 * 소스 분기 거부는 null. {@code errorMessage != null} 이면 실패한 시도다.
 *
 * <p>{@code endedAt} 은 node 시각과 같은 시계(quvi-data JVM 의 {@code LocalDateTime.now()})다 — 발화 상세가
 * 시도를 node 의 시간축 위에 놓는다. 도입 전 기록에는 없다.
 */
public record SqlAttempt(String sql, Long execTimeMs, Integer rowCount, String errorMessage,
                         LocalDateTime endedAt) {
}
