package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.DuckDbHeaders;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.duckdb.DuckDBDriver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — quvi-data ↔ quvi-JVM 임베디드 DuckDB substrate. 실제 duckdb_jdbc 연결로 typed slice 적재 + 조인이 동작하고, 비교 의미
 *          (DECIMAL 정밀도)가 보존되며, Query Scope 종료(close) 시 temp 가 evict 되는지
 *          검증한다. 또한 일부만 substrate 인 조인은 다루지 않고 — 전부 temp 인 조인만 실행된다.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 *          또한 Purpose: property — out-of-core(disk spill) 설정값(memory_limit/temp_directory/
 *          max_temp_directory_size)이 실제 DuckDB session 에 적용/skip
 *          되는지(빈 spill 경로=spill OFF, 채운 절대값=PRAGMA 반영) duckdb_settings() 로 검증한다.
 *
 *          또한 Purpose: incident — 2026-09-22 첨부 표 단독 조회가 SUM(정수 컬럼) 을 쓰면 적재가
 *          "Unsupported parameter type" 으로 죽던 자리(DuckDB SUM(BIGINT) = HUGEINT → BigInteger).
 *          또한 Purpose: incident — 2026-10-19 (#2081) 정밀도 미지정 NUMBER(0,-127) 헤더가 HUGEINT 로
 *          파생돼 DuckDB CAST 가 123.45 를 에러 없이 123 으로 반올림하던 자리.
 *          또한 Purpose: refactor-safety — 적재가 Appender 로 가든 CAST INSERT 로 가든 같은 값이 실리고,
 *          두 경로가 batch 마다 오가도 행 순서가 지켜진다.
 *          또한 Purpose: incident — 2026-11-12 고객사망 Tibero SIN·COS 결과(유효숫자 40자리)를 적재하면
 *          34행 중 28행이 에러 없이 NULL 로 실려 LINEAR_FIT 이 MISSING 으로 거절하던 자리.
 *          또한 Purpose: incident — 2026-10-29 CHAR(n) 열을 뒤 공백째 적재해, 소스에서는 한 행이던 CHAR 코드 ↔ VARCHAR 코드
 *          조인·조건이 에러 없이 0행이 되던 자리.
 *          또한 Purpose: boundary — duckdb_jdbc 1.0.0 은 scale 이 음수인 BigDecimal(Oracle·Tibero NUMBER 가 끝이 0 인 값 10 을
 *          주는 1E+1)을 "negative scale is not supported" 예외로 거절한다 — 적재가 그 값을 문자열로 접어 Appender·INSERT
 *          두 경로 모두 10·1000 이 실린다.
 *          또한 Purpose: invariant — substrate 에서 도는 SQL 은 연결 설정을 바꾸지 못한다(spill PRAGMA 가 건 자원 상한 유지).
 *          또한 Purpose: property — 조립 문장 한 건의 실행 시간에 상한이 있다. 넘으면 문장이 취소돼 다시 쓰라는 에러로
 *          돌아오고, 같은 Query Scope 연결은 다음 문장에 그대로 쓰인다.
 *
 *          캐리어 이행: slice 는 {@link SqlResult}({@link ColumnHeader} + positional
 *          {@code Object[]}), 조회 결과도 {@link SqlResult}. 적재 DDL 타입은 헤더 소스 타입에서
 *          {@code TypeConformanceMapper.fromCarrier} 로 파생한다(적재 타입 문자열 미보존).
 *
 * Rule: DEP-A2, FED-C6, FED-I2, FED-I4, FED-I6, FED-I10, FED-I19, FED-I22, DOC-C4
 */
class FederationSubstrateTest {

    private FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry());

    @AfterEach
    void tearDown() {
        substrate.shutdown();
    }

    private static SqlResult slice(List<ColumnHeader> cols, List<Object[]> rows) {
        return new SqlResult(cols, rows);
    }

    @Test
    @DisplayName("두 typed slice 적재 후 substrate 조인 — DECIMAL 정밀도 보존")
    void materializeAndJoinPreservesDecimal() {
        String wf = "wf-join";
        substrate.materialize(wf, "t_main", slice(
                List.of(new ColumnHeader("id", ColumnType.BIGINT),
                        new ColumnHeader("amount", ColumnType.DECIMAL, 38, 4)),
                List.<Object[]>of(new Object[]{1L, new BigDecimal("12345678901234567890.1234")},
                        new Object[]{2L, new BigDecimal("0.0001")})));

        substrate.materialize(wf, "t_ek", slice(
                List.of(new ColumnHeader("id", ColumnType.BIGINT),
                        new ColumnHeader("label", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{1L, "alpha"},
                        new Object[]{2L, "beta"})));

        SqlResult result = substrate.query(wf,
                "SELECT m.id, m.amount, e.label FROM t_main m JOIN t_ek e ON m.id = e.id ORDER BY m.id");

        assertThat(result.rowCount()).isEqualTo(2);
        assertThat(result.value(result.rows().get(0), "label")).isEqualTo("alpha");
        // 38자리 정밀도가 double 로 뭉개지지 않고 보존된다.
        assertThat(result.value(result.rows().get(0), "amount"))
                .isEqualTo(new BigDecimal("12345678901234567890.1234"));
        assertThat(result.value(result.rows().get(1), "label")).isEqualTo("beta");
    }

    @Test
    @DisplayName("ISO 문자열 → DATE 컬럼 CAST 적재 (BigQuery 핸드오프 경로)")
    void isoStringMaterializesAsDate() {
        String wf = "wf-date";
        substrate.materialize(wf, "t_d", slice(
                List.of(new ColumnHeader("d", ColumnType.DATE)),
                List.<Object[]>of(new Object[]{"2026-06-09"})));

        SqlResult result = substrate.query(wf, "SELECT d FROM t_d");
        assertThat(result.rowCount()).isEqualTo(1);
        // 반환 타입(java.sql.Date / LocalDate)은 드라이버 의존 — 날짜 값 자체가 보존됐는지만 검증.
        assertThat(String.valueOf(result.value(result.rows().get(0), "d"))).isEqualTo("2026-06-09");
    }

    @Test
    @DisplayName("LocalDate 로 오는 날짜(ClickHouse Date) 가 DATE·TIMESTAMP 컬럼에 날짜 그대로 적재된다")
    void localDateMaterializesAsDate() {
        String wf = "wf-localdate";
        substrate.materialize(wf, "t_ld", slice(
                List.of(new ColumnHeader("d", ColumnType.DATE), new ColumnHeader("ts", ColumnType.TIMESTAMP)),
                List.<Object[]>of(new Object[]{LocalDate.of(2026, 6, 9), LocalDate.of(2026, 6, 9)},
                        new Object[]{null, null})));

        SqlResult result = substrate.query(wf, "SELECT CAST(d AS VARCHAR) AS d, CAST(ts AS VARCHAR) AS ts FROM t_ld ORDER BY d");
        assertThat(result.value(result.rows().get(0), "d")).isEqualTo("2026-06-09");
        assertThat(result.value(result.rows().get(0), "ts")).isEqualTo("2026-06-09 00:00:00");
    }

    @Test
    @DisplayName("Query Scope 종료(close) 시 federation temp 가 evict 됨")
    void closeDropsTemps() {
        String wf = "wf-scope";
        substrate.materialize(wf, "t_x", slice(
                List.of(new ColumnHeader("id", ColumnType.BIGINT)),
                List.<Object[]>of(new Object[]{1L})));
        assertThat(substrate.query(wf, "SELECT id FROM t_x").rowCount()).isEqualTo(1);

        substrate.close(wf);

        assertThat(substrate.loadedNames(wf)).isEmpty();
        // 연결이 닫혔으므로 같은 workflowId 의 조인은 적재 안내 에러로 거부된다.
        assertThatThrownBy(() -> substrate.query(wf, "SELECT * FROM t_x"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("openSliceSink — 여러 batch 증분 적재 후 조회 가능 + DECIMAL 보존 (streaming 적재)")
    void openSliceSinkAcceptsBatchesIncrementally() throws Exception {
        String wf = "wf-sink";
        // streaming 생산자가 batch 단위로 흘려보내는 경로 — open(컬럼) 후 accept 를 여러 번 호출한다.
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_stream")) {
            sink.open(List.of(new ColumnHeader("id", ColumnType.BIGINT),
                    new ColumnHeader("amount", ColumnType.DECIMAL, 38, 4)));
            sink.accept(List.<Object[]>of(new Object[]{1L, new BigDecimal("12345678901234567890.1234")}));
            sink.accept(List.<Object[]>of(new Object[]{2L, new BigDecimal("0.0001")},
                    new Object[]{3L, new BigDecimal("9.9999")}));
        }

        SqlResult result = substrate.query(wf, "SELECT id, amount FROM t_stream ORDER BY id");
        assertThat(result.rowCount()).isEqualTo(3);
        // 38자리 정밀도가 batch 적재에서도 double 로 뭉개지지 않고 보존된다.
        assertThat(result.value(result.rows().get(0), "amount"))
                .isEqualTo(new BigDecimal("12345678901234567890.1234"));
        assertThat(result.value(result.rows().get(2), "amount"))
                .isEqualTo(new BigDecimal("9.9999"));
    }

    @Test
    @DisplayName("첨부 표 집계(SUM) 적재 — HUGEINT 가 바인딩 실패로 죽지 않고 무손실로 실린다")
    void hugeIntAggregateSliceMaterializes() throws Exception {
        // 첨부 표 단독 조회의 실제 모양 그대로: DuckDB 에서 집계를 뽑아 substrate 로 적재한다.
        // 값을 손으로 만들지 않는 이유는 전제("SUM(BIGINT) 은 HUGEINT 를 낸다")까지 같이 잠그기 위해서다.
        SqlResult aggregated;
        // 드라이버 직접 — DriverManager 는 사용자 DB 전용 통로다(FederationSubstrate 와 같은 이유).
        try (Connection note = new DuckDBDriver().connect("jdbc:duckdb:", new Properties());
             Statement stmt = note.createStatement()) {
            stmt.execute("CREATE TABLE t (region VARCHAR, goal BIGINT)");
            stmt.execute("INSERT INTO t VALUES ('A', 1000), ('A', 2000), ('B', 4000),"
                    + " ('C', 9223372036854775807), ('C', 9223372036854775807)");
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT region, SUM(goal) AS goal_sum FROM t GROUP BY region ORDER BY region")) {
                aggregated = DuckDbHeaders.readAll(rs);
            }
        }
        assertThat(aggregated.columns().get(1).type()).isEqualTo(ColumnType.HUGEINT);
        assertThat(aggregated.rows().get(0)[1]).isInstanceOf(BigInteger.class);

        String wf = "wf-hugeint";
        substrate.materialize(wf, "t_rt", aggregated);

        SqlResult result = substrate.query(wf, "SELECT region, goal_sum FROM t_rt ORDER BY region");
        assertThat(result.rowCount()).isEqualTo(3);
        assertThat(String.valueOf(result.value(result.rows().get(0), "goal_sum"))).isEqualTo("3000");
        assertThat(String.valueOf(result.value(result.rows().get(1), "goal_sum"))).isEqualTo("4000");
        // long 범위를 넘는 합 — long 으로 접었다면 여기서 잘린 수가 나온다.
        assertThat(String.valueOf(result.value(result.rows().get(2), "goal_sum")))
                .isEqualTo("18446744073709551614");
    }

    @Test
    @DisplayName("정밀도 미지정 NUMBER(0,-127)·numeric(0,0) 적재 — 소수부가 정수로 반올림되지 않는다")
    void unspecifiedPrecisionDecimalKeepsFraction() throws Exception {
        // Oracle thin driver 는 plain NUMBER·AVG/SUM 파생을 (0,-127) 로, pgjdbc 는 제약 없는 numeric 을 (0,0) 으로
        // 보고하며 값은 BigDecimal 그대로 온다. 정수형으로 적재하면 CAST 가 예외 없이 반올림한다(0.5 → 1).
        String wf = "wf-unspecified";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_num")) {
            sink.open(List.of(new ColumnHeader("id", ColumnType.BIGINT),
                    new ColumnHeader("oracle_amount", ColumnType.DECIMAL, 0, -127),
                    new ColumnHeader("pg_amount", ColumnType.DECIMAL, 0, 0)));
            sink.accept(List.<Object[]>of(
                    new Object[]{1L, new BigDecimal("123.45"), new BigDecimal("0.5")}));
        }

        SqlResult result = substrate.query(wf, "SELECT id, oracle_amount, pg_amount FROM t_num");
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat((BigDecimal) result.value(result.rows().get(0), "oracle_amount"))
                .isEqualByComparingTo(new BigDecimal("123.45"));
        assertThat((BigDecimal) result.value(result.rows().get(0), "pg_amount"))
                .isEqualByComparingTo(new BigDecimal("0.5"));
    }

    @Test
    @DisplayName("소수 자릿수가 전체 자릿수보다 큰 NUMBER(3,5) 적재 — Appender·INSERT 두 경로 모두 소수 다섯째 자리까지 실린다")
    void scaleAbovePrecisionDecimalKeepsEveryFractionDigit() throws Exception {
        String wf = "wf-scale-over-precision";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_ratio")) {
            sink.open(List.of(new ColumnHeader("id", ColumnType.BIGINT),
                    new ColumnHeader("ratio", ColumnType.DECIMAL, 3, 5),
                    new ColumnHeader("iv", ColumnType.INTERVAL)));
            // iv 가 비어 있는 batch 는 Appender 로, iv 에 값이 있는 batch 는 CAST INSERT 로 간다.
            sink.accept(List.<Object[]>of(new Object[]{1L, new BigDecimal("0.00123"), null},
                    new Object[]{2L, new BigDecimal("0.00999"), null}));
            sink.accept(List.<Object[]>of(new Object[]{3L, new BigDecimal("0.00123"), "1 day"},
                    new Object[]{4L, new BigDecimal("0.00999"), "1 day"}));
        }

        SqlResult result = substrate.query(wf, "SELECT id, ratio FROM t_ratio ORDER BY id");
        assertThat(result.rows()).extracting(r -> (BigDecimal) result.value(r, "ratio"))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("0.00123"), new BigDecimal("0.00999"),
                        new BigDecimal("0.00123"), new BigDecimal("0.00999"));
    }

    @Test
    @DisplayName("유효숫자·소수 자릿수가 38 을 넘는 DECIMAL 적재 — NULL 이 되지 않고 적재 scale 로 반올림된다")
    void decimalBeyondBinderDigitsIsRoundedNotNulled() throws Exception {
        String wf = "wf-long-decimal";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_trig")) {
            sink.open(List.of(new ColumnHeader("id", ColumnType.BIGINT),
                    new ColumnHeader("s1", ColumnType.DECIMAL, 0, -127)));
            sink.accept(List.<Object[]>of(
                    new Object[]{1L, new BigDecimal("0.8660254037844386467637231707529361834714")},
                    new Object[]{2L, new BigDecimal("-0.4999999999999999999999999999999999999999")},
                    new Object[]{3L, new BigDecimal("1E-40")},
                    new Object[]{4L, new BigDecimal("0.5")}));
        }

        SqlResult result = substrate.query(wf, "SELECT id, s1 FROM t_trig ORDER BY id");
        assertThat(result.rows()).extracting(r -> (BigDecimal) result.value(r, "s1"))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("0.866025404"), new BigDecimal("-0.5"),
                        BigDecimal.ZERO, new BigDecimal("0.5"));
    }

    @Test
    @DisplayName("scale 이 음수인 BigDecimal(Oracle·Tibero NUMBER 의 1E+1·1E+3) 적재 — Appender·INSERT 두 경로 모두 예외 없이 10·1000 이 실린다")
    void negativeScaleDecimalLoadsAsPlainNumber() throws Exception {
        String wf = "wf-negative-scale";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_round")) {
            sink.open(List.of(new ColumnHeader("id", ColumnType.BIGINT),
                    new ColumnHeader("d", ColumnType.DECIMAL, 0, -127),
                    new ColumnHeader("b", ColumnType.BIGINT),
                    new ColumnHeader("iv", ColumnType.INTERVAL)));
            // iv 가 비어 있는 batch 는 Appender 로, iv 에 값이 있는 batch 는 CAST INSERT 로 간다.
            sink.accept(List.<Object[]>of(
                    new Object[]{1L, new BigDecimal("1E+1"), new BigDecimal("1E+1"), null},
                    new Object[]{2L, new BigDecimal("1E+3"), new BigDecimal("1E+3"), null},
                    new Object[]{3L, new BigDecimal("-5E+2"), new BigDecimal("-5E+2"), null},
                    new Object[]{4L, new BigDecimal("0E+2"), new BigDecimal("0E+2"), null}));
            sink.accept(List.<Object[]>of(
                    new Object[]{5L, new BigDecimal("1E+1"), new BigDecimal("1E+1"), "1 day"},
                    new Object[]{6L, new BigDecimal("1E+3"), new BigDecimal("1E+3"), "1 day"},
                    new Object[]{7L, new BigDecimal("-5E+2"), new BigDecimal("-5E+2"), "1 day"},
                    new Object[]{8L, new BigDecimal("0E+2"), new BigDecimal("0E+2"), "1 day"}));
        }

        SqlResult result = substrate.query(wf, "SELECT id, d, b FROM t_round ORDER BY id");
        List<BigDecimal> expected = List.of(new BigDecimal("10"), new BigDecimal("1000"), new BigDecimal("-500"),
                BigDecimal.ZERO, new BigDecimal("10"), new BigDecimal("1000"), new BigDecimal("-500"),
                BigDecimal.ZERO);
        assertThat(result.rows()).extracting(r -> (BigDecimal) result.value(r, "d"))
                .usingElementComparator(BigDecimal::compareTo).containsExactlyElementsOf(expected);
        assertThat(result.rows()).extracting(r -> new BigDecimal(String.valueOf(result.value(r, "b"))))
                .usingElementComparator(BigDecimal::compareTo).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("CHAR 열의 뒤 공백 패딩은 적재되지 않아, VARCHAR 코드와의 조인·조건이 소스에서처럼 맞는다 — 앞 공백과 VARCHAR 의 뒤 공백은 그대로")
    void charPaddingIsNotLoadedSoItMatchesVarchar() throws Exception {
        String wf = "wf-char-pad";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_cust")) {
            sink.open(List.of(new ColumnHeader("cust_no", ColumnType.CHAR),
                    new ColumnHeader("lead", ColumnType.CHAR),
                    new ColumnHeader("memo", ColumnType.VARCHAR)));
            sink.accept(List.<Object[]>of(new Object[]{"C001      ", "  C001  ", "C001  "}));
        }
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_code")) {
            sink.open(List.of(new ColumnHeader("code", ColumnType.VARCHAR),
                    new ColumnHeader("name", ColumnType.VARCHAR)));
            sink.accept(List.<Object[]>of(new Object[]{"C001", "alpha"}));
        }

        SqlResult joined = substrate.query(wf,
                "SELECT c.name FROM t_cust t JOIN t_code c ON t.cust_no = c.code");
        assertThat(joined.rowCount()).isEqualTo(1);
        assertThat(joined.value(joined.rows().get(0), "name")).isEqualTo("alpha");
        assertThat(substrate.query(wf, "SELECT 1 FROM t_cust WHERE cust_no = 'C001'").rowCount()).isEqualTo(1);

        SqlResult kept = substrate.query(wf, "SELECT lead, memo FROM t_cust");
        assertThat(kept.value(kept.rows().get(0), "lead")).isEqualTo("  C001");
        assertThat(kept.value(kept.rows().get(0), "memo")).isEqualTo("C001  ");
    }

    @Test
    @DisplayName("부호 없는 정수의 윗 절반 값이 넘치지 않고 그대로 적재된다 — MSSQL tinyint·MySQL INT/BIGINT UNSIGNED 가 주는 값 그대로")
    void unsignedUpperHalfLoads() throws Exception {
        // 드라이버의 getObject 그대로: MSSQL tinyint 는 Short, MySQL INT UNSIGNED 는 Long, BIGINT UNSIGNED 는 BigInteger.
        String wf = "wf-unsigned";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_unsigned")) {
            sink.open(List.of(new ColumnHeader("status", ColumnType.UTINYINT),
                    new ColumnHeader("id", ColumnType.UINTEGER),
                    new ColumnHeader("big_id", ColumnType.UBIGINT)));
            sink.accept(List.<Object[]>of(
                    new Object[]{(short) 255, 4_294_967_295L, new BigInteger("18446744073709551615")}));
        }

        SqlResult result = substrate.query(wf, "SELECT CAST(status AS VARCHAR) AS s, CAST(id AS VARCHAR) AS i,"
                + " CAST(big_id AS VARCHAR) AS b FROM t_unsigned");
        Object[] row = result.rows().get(0);
        assertThat(List.of(result.value(row, "s"), result.value(row, "i"), result.value(row, "b")))
                .containsExactly("255", "4294967295", "18446744073709551615");
    }

    @Test
    @DisplayName("소스 표기 문자열로 읽힌 timetz·interval·uuid·json 이 DuckDB 의 그 타입으로 적재된다 — PostgreSQL interval 의 '+' 부호 포함")
    void sourceTextLoadsAsTimeTzIntervalUuidJson() throws Exception {
        // SqlExecutor 가 PostgreSQL 에서 읽는 그대로의 표기. interval 은 부호가 바뀌는 필드 앞에 '+' 가 붙는다.
        String wf = "wf-vendor-named";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_named")) {
            sink.open(List.of(new ColumnHeader("tz", ColumnType.TIME_TZ),
                    new ColumnHeader("iv", ColumnType.INTERVAL),
                    new ColumnHeader("id", ColumnType.UUID),
                    new ColumnHeader("doc", ColumnType.JSON),
                    new ColumnHeader("ratio", ColumnType.REAL)));
            sink.accept(List.<Object[]>of(
                    new Object[]{"12:34:56+09", "-1 days +02:03:00", "a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11",
                            "{\"a\": [1, 2]}", 1.5f},
                    new Object[]{null, "1 year -2 mons +3 days", null, null, null}));
        }

        SqlResult result = substrate.query(wf, "SELECT typeof(tz) AS t1, typeof(iv) AS t2, typeof(id) AS t3,"
                + " typeof(doc) AS t4, typeof(ratio) AS t5, CAST(tz AS VARCHAR) AS tz_text,"
                + " CAST(DATE '2026-07-02' + iv AS VARCHAR) AS shifted, doc->>'$.a[1]' AS second, tz IS NULL AS tz_null"
                + " FROM t_named ORDER BY tz_null");
        Object[] first = result.rows().get(0);
        assertThat(List.of(result.value(first, "t1"), result.value(first, "t2"), result.value(first, "t3"),
                result.value(first, "t4"), result.value(first, "t5")))
                .containsExactly("TIME WITH TIME ZONE", "INTERVAL", "UUID", "JSON", "FLOAT");
        assertThat(result.value(first, "tz_text")).isEqualTo("12:34:56+09");
        assertThat(result.value(first, "shifted")).isEqualTo("2026-07-01 02:03:00");
        assertThat(String.valueOf(result.value(first, "second"))).isEqualTo("2");
        // NULL 은 NULL 로 — 빈 문자열이나 CAST 실패가 되지 않는다.
        assertThat(result.value(result.rows().get(1), "tz_null")).isEqualTo(true);
        assertThat(result.value(result.rows().get(1), "shifted")).isEqualTo("2027-05-05 00:00:00");
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource(delimiter = '|', value = {
            "+01-02|1 year 2 months",
            "-01-02|-1 year -2 months",
            "+03 04:05:06.789000|3 days 04:05:06.789",
            "-03 04:05:06.789000|-3 days -04:05:06.789",
            "1-2 -3 4:5:6.5|1 year 2 months -3 days 04:05:06.5",
            "-1-2 3 -4:5:6|-1 year -2 months 3 days -04:05:06",
            "0-0 0 0:0:0|0 seconds"})
    @DisplayName("Oracle·BigQuery 의 interval 표기도 INTERVAL 로 적재되고 같은 기간이 된다")
    void sqlStandardAndBigQueryIntervalNotationLoadsAsInterval(String source, String duckDbLiteral) throws Exception {
        String wf = "wf-interval-notation";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_iv")) {
            sink.open(List.of(new ColumnHeader("iv", ColumnType.INTERVAL)));
            sink.accept(List.<Object[]>of(new Object[]{source}));
        }

        SqlResult result = substrate.query(wf, "SELECT typeof(iv) AS t, CAST(iv AS VARCHAR) AS got,"
                + " CAST(CAST('" + duckDbLiteral + "' AS INTERVAL) AS VARCHAR) AS want FROM t_iv");
        Object[] row = result.rows().get(0);
        assertThat(result.value(row, "t")).isEqualTo("INTERVAL");
        assertThat(result.value(row, "got")).isEqualTo(result.value(row, "want"));
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("Appender 로 실린 값은 CAST(? AS 적재타입) INSERT 로 실린 값과 같다 — 시간대가 UTC 가 아닌 세션에서도")
    void appendedValuesEqualCastInsert() throws Exception {
        // 한 batch 에는 한 타입의 값만 — 다른 값이 섞이면 batch 가 INSERT 로 가서 Appender 경로를 비교하지 못한다.
        Map<ColumnHeader, List<Object>> cases = new LinkedHashMap<>();
        cases.put(new ColumnHeader("x", ColumnType.BOOLEAN), Arrays.asList(true, false, "true", "f", null));
        cases.put(new ColumnHeader("x", ColumnType.BIGINT), Arrays.asList((byte) -5, (short) 300, 42, -7L,
                Long.MAX_VALUE, 1.5f, 2.5d, new BigDecimal("12.5"), "123", null));
        cases.put(new ColumnHeader("x", ColumnType.DECIMAL, 18, 2), Arrays.asList(42, 0.125d, 0.1f,
                new BigDecimal("123.456"), new BigDecimal("0.001"), "12.345", null));
        cases.put(new ColumnHeader("x", ColumnType.DECIMAL, 0, -127), Arrays.asList(
                new BigDecimal("-99999999999999999999.123456789"),
                new BigDecimal("0.00000000000000000000000000000000000001"), null));
        cases.put(new ColumnHeader("x", ColumnType.DECIMAL, 30, 0),
                Arrays.asList("123456789012345678901234567890", 5L, null));
        cases.put(new ColumnHeader("x", ColumnType.REAL), Arrays.asList(1.5f, 0.1d, null));
        cases.put(new ColumnHeader("x", ColumnType.DOUBLE), Arrays.asList(0.1d, 1e20d, Double.NaN, -0.0d, 0.1f,
                new BigDecimal("1.25"), 7L, null));
        cases.put(new ColumnHeader("x", ColumnType.DATE), Arrays.asList(Date.valueOf("2024-01-02"),
                Date.valueOf("1500-03-01"), "2024-01-02", null));
        cases.put(new ColumnHeader("x", ColumnType.TIMESTAMP), Arrays.asList(
                Timestamp.valueOf("2024-01-02 03:04:05.123456789"), Timestamp.valueOf("1900-01-01 00:00:00"),
                LocalDateTime.of(2024, 1, 2, 3, 4, 5), Date.valueOf("2024-01-02"), "2024-01-02 03:04:05",
                "2024-01-02T03:04:05+09:00", null));
        cases.put(new ColumnHeader("x", ColumnType.TIMESTAMP_TZ), Arrays.asList(
                OffsetDateTime.of(2024, 1, 2, 3, 4, 5, 123_456_789, ZoneOffset.ofHours(9)),
                OffsetDateTime.of(1, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC),
                OffsetDateTime.of(2024, 7, 1, 23, 0, 0, 0, ZoneOffset.ofHours(-5)), null));
        cases.put(new ColumnHeader("x", ColumnType.UUID),
                Arrays.asList("550e8400-e29b-41d4-a716-446655440000", null));
        cases.put(new ColumnHeader("x", ColumnType.VARCHAR), Arrays.asList("abc", "", 42, 1.5d, 0.1f,
                new BigDecimal("1000.50"), null));

        String wf = "wf-appender";
        openConnection(substrate, wf);
        Connection substrateCon = ((Map<String, Connection>) ReflectionTestUtils.getField(substrate, "connections"))
                .get(wf);
        // substrate 는 설정이 잠겨 있다 — 비교 연결을 substrate 의 TimeZone 에 맞춘다.
        String timeZone;
        try (Statement stmt = substrateCon.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT current_setting('TimeZone')")) {
            rs.next();
            timeZone = rs.getString(1);
        }
        try (Connection reference = new DuckDBDriver().connect("jdbc:duckdb:", new Properties());
             Statement refStmt = reference.createStatement()) {
            refStmt.execute("SET TimeZone = '" + timeZone + "'");
            int n = 0;
            for (Map.Entry<ColumnHeader, List<Object>> c : cases.entrySet()) {
                String table = "t_case" + n++;
                String loadType = TypeConformanceMapper.fromCarrier(c.getKey());
                List<Object[]> rows = new ArrayList<>();
                for (Object v : c.getValue()) {
                    rows.add(new Object[]{v});
                }
                try (FederationSliceSink sink = substrate.openSliceSink(wf, table)) {
                    sink.open(List.of(c.getKey()));
                    sink.accept(rows);
                }
                refStmt.execute("CREATE TABLE " + table + " (x " + loadType + ")");
                try (PreparedStatement ps = reference.prepareStatement(
                        "INSERT INTO " + table + " VALUES (CAST(? AS " + loadType + "))")) {
                    for (Object v : c.getValue()) {
                        ps.setObject(1, v);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                String read = "SELECT CAST(x AS VARCHAR) FROM " + table;
                assertThat(texts(substrateCon, read)).as(loadType + " " + c.getValue())
                        .containsExactlyElementsOf(texts(reference, read));
            }
        }
    }

    @Test
    @DisplayName("Appender 로 못 싣는 값이 섞인 batch 는 INSERT 로 가고, batch 가 오간 순서대로 행이 쌓인다")
    void batchesThatCannotBeAppendedKeepRowOrder() throws Exception {
        String wf = "wf-mixed";
        try (FederationSliceSink sink = substrate.openSliceSink(wf, "t_mixed")) {
            sink.open(List.of(new ColumnHeader("id", ColumnType.BIGINT),
                    new ColumnHeader("iv", ColumnType.INTERVAL)));
            sink.accept(List.<Object[]>of(new Object[]{1L, null}, new Object[]{2L, null}));
            sink.accept(List.<Object[]>of(new Object[]{3L, "-1 days +02:03:00"}));
            sink.accept(List.<Object[]>of(new Object[]{4L, null}));
        }

        SqlResult result = substrate.query(wf, "SELECT id, CAST(iv AS VARCHAR) AS iv FROM t_mixed");
        assertThat(result.rows().stream().map(r -> result.value(r, "id")).toList())
                .containsExactly(1L, 2L, 3L, 4L);
        assertThat(result.value(result.rows().get(2), "iv")).isEqualTo("-1 day 02:03:00");
    }

    private static List<String> texts(Connection con, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement stmt = con.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    // ── out-of-core(spill) PRAGMA 적용/skip (property) ─────────────────────────

    @Test
    @DisplayName("(a) 채운 절대값이 DuckDB session 에 적용됨 — memory_limit/temp_directory/max_temp")
    void spillPragmasAppliedWhenConfigured() throws IOException {
        Path tempDir = Files.createTempDirectory("fed-spill-applied-");
        configure(spillSettings("1500MB", tempDir.toString(), "5GB"));
        String wf = "wf-pragma-on";
        openConnection(substrate, wf);

        // temp_directory 는 경로 문자열 그대로 반영(정규화 없음).
        assertThat(setting(substrate, wf, "temp_directory")).isEqualTo(tempDir.toString());
        // 크기 설정은 DuckDB 가 단위 정규화(GiB 등)하므로 byte 동치로 비교(±15% 허용).
        assertThat(toBytes(setting(substrate, wf, "memory_limit")))
                .isBetween(1_200_000_000L, 1_800_000_000L);   // 1500MB ≈ 1.5e9 (DuckDB MB=10^6)
        assertThat(toBytes(setting(substrate, wf, "max_temp_directory_size")))
                .isBetween(4_000_000_000L, 6_000_000_000L);   // 5GB ≈ 5e9
    }

    @Test
    @DisplayName("(b) spill 경로가 빈 값이면 spill 을 끈다 — 기동 sweep 이 모르는 드라이버 기본 경로(.tmp)에 잔해를 남기지 않는다")
    void spillDisabledWhenTempDirectoryBlank() {
        configure(spillSettings("1500MB", "", "5GB"));
        String wf = "wf-pragma-off";
        openConnection(substrate, wf);

        // 그냥 두면 duckdb_jdbc 1.0.0(pom 고정)은 작업 디렉토리의 ".tmp" 로 spill 한다. 빈 문자열이 DuckDB 의 spill OFF.
        assertThat(setting(substrate, wf, "temp_directory")).isEmpty();
    }

    @Test
    @DisplayName("(d) temp_directory 미존재 경로는 materialize 시 best-effort 로 생성됨")
    void tempDirectoryCreatedOnMaterialize() throws IOException {
        Path base = Files.createTempDirectory("fed-spill-mkdir-");
        Path spill = base.resolve("nested").resolve("spill");   // 아직 없는 하위경로
        assertThat(Files.exists(spill)).isFalse();
        configure(spillSettings("1500MB", spill.toString(), "5GB"));

        openConnection(substrate, "wf-mkdir");

        assertThat(Files.isDirectory(spill)).isTrue();
    }

    // ── 하드닝 · streaming · scope 상한 ────────────────────────────────────────

    @Test
    @DisplayName("substrate 에서 도는 SQL 은 파일시스템을 못 읽는다 — 조립 문장의 저자가 agent 다")
    void agentSqlCannotEscapeToFilesystem() throws IOException {
        Path secret = Files.createTempFile("fed-substrate-secret-", ".csv");
        Files.writeString(secret, "col\nsomething-sensitive\n");
        String wf = "wf-escape";
        openConnection(substrate, wf);

        assertThatThrownBy(() -> substrate.query(wf,
                "SELECT * FROM read_csv('" + secret + "', header=true)"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("disabled through configuration");
    }

    @Test
    @DisplayName("substrate 에서 도는 SQL 은 연결 설정을 못 바꾼다 — spill PRAGMA 가 건 상한이 그대로 남는다")
    void agentSqlCannotLiftTheResourceLimits() {
        configure(spillSettings("1500MB", "", "5GB"));
        String wf = "wf-lock";
        openConnection(substrate, wf);

        assertThatThrownBy(() -> substrate.query(wf, "SET memory_limit = '64GB'"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("configuration has been locked");
        assertThat(toBytes(setting(substrate, wf, "memory_limit")))
                .isBetween(1_200_000_000L, 1_800_000_000L);
    }

    @Test
    @DisplayName("queryStreaming — 조립 결과를 batch 로 흘리고 정확한 전체 행 수를 돌려준다")
    void queryStreamingFlowsInBatches() {
        String wf = "wf-stream-out";
        // batch 경계(1000)를 넘겨 흘림이 실제로 여러 번 일어나게 한다.
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 2500; i++) {
            rows.add(new Object[]{(long) i});
        }
        substrate.materialize(wf, "t_big",
                slice(List.of(new ColumnHeader("id", ColumnType.BIGINT)), rows));

        List<ColumnHeader> header = new ArrayList<>();
        List<Integer> batchSizes = new ArrayList<>();
        long total = substrate.queryStreaming(wf, "SELECT id FROM t_big ORDER BY id",
                new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                        header.addAll(columns);
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                        batchSizes.add(batch.size());
                    }
                });

        assertThat(total).isEqualTo(2500);
        assertThat(header).extracting(ColumnHeader::name).containsExactly("id");
        // 한 번에 다 주지 않는다 — 그것이 힙 상한을 만드는 성질이다.
        assertThat(batchSizes).hasSizeGreaterThan(1);
        assertThat(batchSizes.stream().mapToInt(Integer::intValue).sum()).isEqualTo(2500);
        assertThat(batchSizes).allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(1000));
    }

    @Test
    @DisplayName("동시 Query Scope 상한 — 상한 도달 시 대기 없이 거절, 종료하면 자리가 돌아온다")
    void concurrentScopeLimitRefusesThenRecovers() {
        configure(FederationSubstrate.Settings.builder().maxConcurrentScopes(2).build());

        openConnection(substrate, "wf-a");
        openConnection(substrate, "wf-b");

        assertThatThrownBy(() -> openConnection(substrate, "wf-c"))
                .isInstanceOf(FederationScopeLimitException.class);

        substrate.close("wf-a");
        openConnection(substrate, "wf-c");   // 반납된 자리를 쓴다
        assertThat(substrate.query("wf-c", "SELECT id FROM t_probe").rowCount()).isEqualTo(1);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    @DisplayName("조립 문장이 실행 시간 상한을 넘으면 취소되고, 같은 Query Scope 는 다음 문장을 돌린다")
    void assemblyOverTimeLimitIsCancelledAndScopeStaysUsable() {
        configure(FederationSubstrate.Settings.builder().queryTimeoutSeconds(1).duckDbThreads(1).build());
        openConnection(substrate, "wf-slow");

        // 10^12 행 CROSS JOIN — 상한이 없으면 이 테스트 timeout 안에 끝나지 않는다.
        assertThatThrownBy(() -> substrate.query("wf-slow",
                "SELECT count(*) FROM range(1000000) a, range(1000000) b WHERE (a.range + b.range) % 7 = 3"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("실행 시간 상한(1초)");

        assertThat(substrate.query("wf-slow", "SELECT id FROM t_probe").rowCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("기동 시 이전 기동의 spill 잔해를 회수한다 — DuckDB 가 만든 이름만")
    void startupSweepsOrphanSpillOnly() throws IOException {
        Path spill = Files.createTempDirectory("fed-spill-sweep-");
        // SIGKILL 로 남은 잔해(정상 close 는 스스로 걷는다).
        Path orphan = Files.writeString(spill.resolve("duckdb_temp_storage-0.tmp"), "leftover");
        // 운영자가 이 값을 전용 디렉토리가 아닌 곳으로 잡은 배포 — 남의 파일은 건드리지 않는다.
        Path bystander = Files.writeString(spill.resolve("someone-elses.log"), "keep me");
        configure(spillSettings("1500MB", spill.toString(), "5GB"));

        substrate.init();

        assertThat(Files.exists(orphan)).isFalse();
        assertThat(Files.exists(bystander)).isTrue();
    }

    // ── helpers ───────────────────────────────────────────────────────────────────────────────

    /** 이 테스트의 substrate 를 그 설정으로 새로 만든 것으로 바꾼다(tearDown 이 새 것을 닫는다). */
    private void configure(FederationSubstrate.Settings settings) {
        substrate.shutdown();
        substrate = new FederationSubstrate(new LoadLineageRegistry(), settings);
    }

    private static FederationSubstrate.Settings spillSettings(String memLimit, String tempDir, String maxTemp) {
        return FederationSubstrate.Settings.builder()
                .duckDbMemoryLimit(memLimit).duckDbTempDirectory(tempDir).duckDbMaxTempDirectorySize(maxTemp)
                .build();
    }

    /** 연결을 열어 applySpillPragmas 를 발화시킨다(작은 더미 테이블 적재). */
    private static void openConnection(FederationSubstrate s, String wf) {
        s.materialize(wf, "t_probe", slice(
                List.of(new ColumnHeader("id", ColumnType.BIGINT)),
                List.<Object[]>of(new Object[]{1L})));
    }

    /** duckdb_settings() 의 value(모든 setting 에 안전 — current_setting 미지원 이름 에러 회피). */
    private static String setting(FederationSubstrate s, String wf, String name) {
        SqlResult r = s.query(wf,
                "SELECT value FROM duckdb_settings() WHERE name = '" + name + "'");
        return r.isEmpty() ? null : String.valueOf(r.value(r.rows().get(0), "value"));
    }

    /** DuckDB 크기 표기("1.4 GiB", "256.0 MiB", "0 bytes") → byte. iB 단위는 1024 기반. */
    private static long toBytes(String v) {
        String[] parts = v.trim().split("\\s+");
        double num = Double.parseDouble(parts[0]);
        String unit = parts.length > 1 ? parts[1] : "bytes";
        long mult = switch (unit) {
            case "KiB" -> 1024L;
            case "MiB" -> 1024L * 1024;
            case "GiB" -> 1024L * 1024 * 1024;
            case "TiB" -> 1024L * 1024 * 1024 * 1024;
            default -> 1L;
        };
        return (long) (num * mult);
    }

    @Test
    @DisplayName("하드닝이 실패하면 방금 연 연결을 닫고 scope permit 을 돌려준다")
    void failedHardeningClosesTheJustOpenedConnectionAndReturnsThePermit() throws Exception {
        FederationSubstrate s = new FederationSubstrate(new LoadLineageRegistry(),
                FederationSubstrate.Settings.builder().maxConcurrentScopes(1).build());
        Connection con = mock(Connection.class);
        // 설정 단계의 첫 Statement 생성에서 실패 — 하드닝(enable_external_access)까지 못 간다
        when(con.createStatement()).thenThrow(new SQLException("boom"));
        DuckDBDriver driver = mock(DuckDBDriver.class);
        when(driver.connect(anyString(), any()))
                .thenReturn(con);
        ReflectionTestUtils.setField(s, "duckDbDriver", driver);

        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(s, "openScope", "wf-fail"))
                .isInstanceOf(BusinessException.class);

        verify(con).close();
        // permit 가 돌아와 있으면 다시 열 수 있다 — 안 돌아왔으면 FederationScopeLimitException
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(s, "openScope", "wf-again"))
                .isNotInstanceOf(FederationScopeLimitException.class);
    }
}
