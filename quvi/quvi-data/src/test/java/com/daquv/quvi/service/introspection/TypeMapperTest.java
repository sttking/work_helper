package com.daquv.quvi.service.introspection;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — `TypeMapper.mapDbTypeToDataType` 의 vendor-specific 컬럼 타입 →
 *          canonical bucket (`varchar` / `integer` / `number` / `date` / `datetime` / `time` / `boolean`)
 *          매핑 (CLAUDE.md `DB compatibility` 정책 — Oracle/PG/MySQL/BigQuery 등 어떤 DBMS 도
 *          벤더 종속 없이 동작). 매핑 변경 시 SL/agent 다운스트림이 타입 기반 분기 (예: 숫자
 *          aggregation, 날짜 비교) 가 깨지므로 정량 lock 이 가치 있음.
 *            - exact match: integer/bigint/smallint/tinyint → integer; float/double precision/
 *              binary_double/money → number; varchar/text/clob/long/nvarchar2/string → varchar;
 *              date / time[tz] / timestamp[tz] / datetime → date/time/datetime; boolean/bool → boolean
 *            - numeric/decimal/number parameterized: scale>0 → number, scale=0 → integer
 *            - fallback substring matching (uint → integer, char_* → varchar, ...)
 *            - 미인식 타입 → varchar (default 안전 bucket)
 *            - case + whitespace insensitive
 *
 *          Purpose: incident — `int_but_not_point`·`interval_is_not_integer` 는 "point"·"interval" 이
 *          `int` substring 매칭으로 integer 가 되지 않도록 guard. spatial geometry 타입을 숫자로 처리해 prod 깨진 사례
 *          예방 (CLAUDE.md `Testing > Test purpose`).
 */
class TypeMapperTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void null_or_blank_returns_varchar(String input) {
        assertThat(TypeMapper.mapDbTypeToDataType(input)).isEqualTo("varchar");
    }

    @ParameterizedTest
    @CsvSource({
            // exact match
            "integer, integer",
            "bigint, integer",
            "smallint, integer",
            "tinyint, integer",
            "float, number",
            "double precision, number",
            "binary_double, number",
            "money, number",
            "varchar, varchar",
            "text, varchar",
            "character varying, varchar",
            "varchar2, varchar",
            "clob, varchar",
            "long, varchar",
            "nvarchar2, varchar",
            "string, varchar",
            "date, date",
            "time, time",
            "timetz, time",
            "time without time zone, time",
            "time with time zone, time",
            "timestamp, datetime",
            "timestamptz, datetime",
            "timestamp without time zone, datetime",
            "timestamp with time zone, datetime",
            "datetime, datetime",
            "boolean, boolean",
            "bool, boolean"
    })
    void exact_match_mapping(String input, String expected) {
        assertThat(TypeMapper.mapDbTypeToDataType(input)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            // numeric/decimal/number parameterized parsing
            "'numeric(10,2)', number",
            "'decimal(5)', integer",
            "'NUMBER(19,0)', number",
            "'NUMBER(10)', integer",
            "numeric, number",
            "decimal, number",
            "number, number"
    })
    void numeric_decimal_number_parenthesized(String input, String expected) {
        assertThat(TypeMapper.mapDbTypeToDataType(input)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            // fallback patterns: contains "int"/"float"/"char"/"timestamp"/"bool"/etc
            "uint, integer",
            "custom_int_type, integer",
            "double_precision_xyz, number",
            "my_float_val, number",
            "char_array, varchar",
            "text_blob, varchar",
            "varchar_special, varchar",
            "timestamp_tz_like, datetime",
            "boolean_flag, boolean"
    })
    void fallback_patterns(String input, String expected) {
        assertThat(TypeMapper.mapDbTypeToDataType(input)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "unknowntype", "enum", "xml", "geometry", "uuid", "blob", "bytea"
    })
    void unknown_types_default_to_varchar(String input) {
        assertThat(TypeMapper.mapDbTypeToDataType(input)).isEqualTo("varchar");
    }

    @Test
    void case_and_whitespace_insensitive() {
        assertThat(TypeMapper.mapDbTypeToDataType("  VARCHAR  ")).isEqualTo("varchar");
        assertThat(TypeMapper.mapDbTypeToDataType("BigInt")).isEqualTo("integer");
        assertThat(TypeMapper.mapDbTypeToDataType("TIMESTAMP WITHOUT TIME ZONE")).isEqualTo("datetime");
    }

    @Test
    void int_but_not_point() {
        // "point" should not match integer fallback — this is the explicit guard
        assertThat(TypeMapper.mapDbTypeToDataType("point")).isEqualTo("varchar");
    }

    @ParameterizedTest
    @ValueSource(strings = {"interval", "INTERVAL DAY(2) TO SECOND(6)", "interval year to month"})
    void interval_is_not_integer(String input) {
        assertThat(TypeMapper.mapDbTypeToDataType(input)).isEqualTo("varchar");
    }
}
