package com.daquv.quvi.dto.savedsql;

/** Saved SQL 의 자리를 누가 정했나. 이 값이 생기기 전 행은 null — 분석이 만든 것으로 읽는다. */
public enum ParameterOrigin {
    DATA_ENDPOINT,
    PERSON,
    ANALYSIS
}
