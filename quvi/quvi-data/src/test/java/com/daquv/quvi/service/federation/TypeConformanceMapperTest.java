package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 타입 conformance 표가 적재 변환의 단일 진실이다. 소스 타입(캐리어 헤더 {@code ColumnType}+precision/scale) → DuckDB 적재 타입
 *          변환이 비교 의미(정밀도·tz·날짜/시각)를 보존하고, prior-art가 범한 손실
 *          패턴을 금지하는지 잠근다:
 *          (1) NUMBER/NUMERIC → DECIMAL(p,s) (scale=0이면 HUGEINT/BIGINT), double 금지,
 *              정밀도가 미지정인 DECIMAL 은 정수형으로 load 되지 않는다 — 정수 접기는 source 가
 *              scale=0 을 말했을 때뿐이다, scale 이 precision 보다 크면 폭을 넓혀 scale 을 지킨다,
 *          (2) TIMESTAMP WITH TIME ZONE → TIMESTAMPTZ (tz 보존), DATE/TIME 분리,
 *          (3) 정확한 {@code ColumnType} 토큰 판정(부분문자열 매칭 아님),
 *          (4) BigQuery NUMERIC/BIGNUMERIC 이 도착하는 DECIMAL(p,s) → DECIMAL 적재 (double 금지 +
 *              precision 예산 규칙; BQ→캐리어 매핑 자체는 BigQueryService 소관, 여기선 캐리어→DuckDB).
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * <p>주의: {@code fromJdbc}/{@code fromBigQueryStandardType} 는 삭제됐다. 이제 캐리어 헤더의
 * 소스 타입에서 {@link TypeConformanceMapper#fromCarrier(ColumnType, Integer, Integer)} 로 적재 타입을
 * 파생한다. JDBC/BQ 원문 → {@code ColumnType} 매핑은 각각 {@code ColumnType.fromJdbc}/BigQueryService 에서
 * 검증되고, 본 테스트는 그 산물(캐리어 소스 타입)의 적재 변환만 잠근다.
 *
 * Rule: FED-C6, FED-I1, FED-I2, FED-I4
 */
class TypeConformanceMapperTest {

    // ===== Appendix 표: NUMERIC/DECIMAL 은 정밀도·정수성 보존 (double 금지) =====

    @Test
    @DisplayName("Oracle NUMBER(38) (scale=0) → HUGEINT (38자리→double 손실 금지)")
    void oracleNumber38ToHugeint() {
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 38, 0)).isEqualTo("HUGEINT");
    }

    @Test
    @DisplayName("작은 정수 NUMERIC(10,0) → BIGINT")
    void smallIntegerNumericToBigint() {
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 10, 0)).isEqualTo("BIGINT");
    }

    @Test
    @DisplayName("DECIMAL(18,2) → 원본 (p,s) 보존 (DuckDB 기본 DECIMAL(18,3) 절단 방지)")
    void decimalPreservesPrecisionScale() {
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 18, 2)).isEqualTo("DECIMAL(18,2)");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 38, 4)).isEqualTo("DECIMAL(38,4)");
    }

    @Test
    @DisplayName("소수 자릿수가 전체 자릿수보다 큰 NUMBER(3,5) → DECIMAL(5,5) — 소수 자릿수를 줄이지 않는다")
    void scaleAbovePrecisionKeepsScale() {
        // Oracle NUMBER(3,5)·PostgreSQL 15+ numeric(3,5) 는 0.00123 을 담는다. DuckDB 는 scale > width 를 거부하므로
        // 폭을 scale 까지 넓혀야 하고, scale 을 precision 으로 줄이면 0.00123 이 에러 없이 0.001 로 실린다.
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 3, 5)).isEqualTo("DECIMAL(5,5)");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 10, 38)).isEqualTo("DECIMAL(38,38)");
        // scale 이 DuckDB 상한을 넘으면 무손실이 불가능하다 — 그래도 DuckDB 가 받는 타입이어야 한다.
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 3, 40)).startsWith("DECIMAL(38,");
    }

    @Test
    @DisplayName("정밀도 미지정 NUMBER 는 정수로 접지 않는다 — Oracle (0,-127)·FLOAT(126,-127)·PG numeric (0,0) → DECIMAL(38,9)")
    void unspecifiedPrecisionDecimalIsNotFoldedToInteger() {
        // 정수로 접으면 DuckDB CAST 가 123.45 를 에러 없이 123 으로 반올림한다(#2081). -127 은 Oracle 의
        // "소수점 위치 미지정" sentinel 이지 정수가 아니다.
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 0, -127)).isEqualTo("DECIMAL(38,9)");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 126, -127)).isEqualTo("DECIMAL(38,9)");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 0, 0)).isEqualTo("DECIMAL(38,9)");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, null, null)).isEqualTo("DECIMAL(38,9)");
        // precision 불명이어도 scale 이 양수면 그 scale 을 믿는다.
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 0, 4)).isEqualTo("DECIMAL(38,4)");
    }

    // ===== Appendix 표: tz·날짜/시각 분리 =====

    @Test
    @DisplayName("TIMESTAMP WITH TIME ZONE → TIMESTAMPTZ (tz 소실 금지)")
    void timestampTzPreserved() {
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.TIMESTAMP_TZ, null, null))
                .isEqualTo("TIMESTAMPTZ");
    }

    @Test
    @DisplayName("DATE/TIME 은 각각 분리 (TIMESTAMP 로 뭉개지 않음)")
    void dateTimeSeparated() {
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DATE, null, null)).isEqualTo("DATE");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.TIME, null, null)).isEqualTo("TIME");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.TIMESTAMP, null, null)).isEqualTo("TIMESTAMP");
    }

    // ===== 폭(width) 보존 + 정확 토큰 매칭 =====

    @Test
    @DisplayName("정수/부동소수 폭 보존")
    void numericWidths() {
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.INTEGER, null, null)).isEqualTo("INTEGER");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.BIGINT, null, null)).isEqualTo("BIGINT");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DOUBLE, null, null)).isEqualTo("DOUBLE");
        // ⚠️ REAL(32-bit) 은 DuckDB 문자열 "FLOAT" 로 나간다 (DuckDB FLOAT=32-bit).
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.REAL, null, null)).isEqualTo("FLOAT");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.BOOLEAN, null, null)).isEqualTo("BOOLEAN");
    }

    @Test
    @DisplayName("정확한 ColumnType 토큰으로 판정 — 문자 타입은 VARCHAR (부분문자열 매칭 아님)")
    void exactTokenNotSubstring() {
        // 문자 계열은 이름에 'INT' 가 들어가는 vendor 타입과 무관하게 VARCHAR 로 — POINT/MINT 오분류 불가.
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.VARCHAR, null, null)).isEqualTo("VARCHAR");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.CHAR, null, null)).isEqualTo("VARCHAR");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.CLOB, null, null)).isEqualTo("VARCHAR");
    }

    // ===== BigQuery 산 캐리어 소스 타입 (BQ→ColumnType 매핑은 BigQueryService 소관) =====

    @Test
    @DisplayName("BQ NUMERIC(38,9)/BIGNUMERIC(76,38) → DECIMAL(38,9) (double 금지 + precision 예산)")
    void bigQueryNumericNotDouble() {
        // BigQueryService: NUMERIC → DECIMAL(38,9), BIGNUMERIC → DECIMAL(76,38). 둘 다 적재는 DECIMAL(38,9).
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 38, 9)).isEqualTo("DECIMAL(38,9)");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DECIMAL, 76, 38)).isEqualTo("DECIMAL(38,9)");
    }

    @Test
    @DisplayName("BQ TIMESTAMP→TIMESTAMPTZ, DATETIME→TIMESTAMP, FLOAT64→DOUBLE (캐리어 소스 타입 기준)")
    void bigQueryTemporalAndFloat() {
        // BigQueryService 가 부여하는 소스 타입: TIMESTAMP→TIMESTAMP_TZ, DATETIME→TIMESTAMP, FLOAT64→DOUBLE 등.
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.TIMESTAMP_TZ, null, null)).isEqualTo("TIMESTAMPTZ");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.TIMESTAMP, null, null)).isEqualTo("TIMESTAMP");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DATE, null, null)).isEqualTo("DATE");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.TIME, null, null)).isEqualTo("TIME");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.DOUBLE, null, null)).isEqualTo("DOUBLE");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.BIGINT, null, null)).isEqualTo("BIGINT");
        assertThat(TypeConformanceMapper.fromCarrier(ColumnType.VARCHAR, null, null)).isEqualTo("VARCHAR");
    }
}
