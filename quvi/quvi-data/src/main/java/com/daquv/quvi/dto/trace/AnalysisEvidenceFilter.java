package com.daquv.quvi.dto.trace;

import java.time.LocalDate;

/**
 * 분석 근거 모아 보기의 공통 필터 — 모두 null 이면 "거르지 않는다". 읽을 수 있는 범위는 필터가 아니라 요청자의 신원에서
 * 나온다.
 *
 * @param from    이 날부터(포함), {@code to} 는 이 날까지(포함)
 * @param userId  행위자 id — {@code userMatch} 가 정한 방식으로 건다
 * @param channel 발화 행의 channel — 비우면 거르지 않는다
 */
public record AnalysisEvidenceFilter(Long universeId, LocalDate from, LocalDate to, String userId,
                                     UserMatch userMatch, String channel) {

    public static final AnalysisEvidenceFilter ANY = new AnalysisEvidenceFilter(null, null, null, null, null, null);

    /** {@code CONTAINS} 는 id 조각(대소문자 무시), {@code EXACT} 는 정확히 그 id 하나 — 전체 모아 보기에서 계정을 골라 넘어올 때. */
    public enum UserMatch {
        CONTAINS, EXACT;

        public static UserMatch of(boolean exact) {
            return exact ? EXACT : CONTAINS;
        }
    }

    public AnalysisEvidenceFilter {
        if (userMatch == null) {
            userMatch = UserMatch.CONTAINS;
        }
    }
}
