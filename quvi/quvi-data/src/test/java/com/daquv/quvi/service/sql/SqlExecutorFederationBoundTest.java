package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.TypeConformanceMapper;
import org.duckdb.DuckDBDriver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.StringReader;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Struct;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-06-11 federation slice 716,760행 OOM. 한도 검사가 slice 전체를 힙에
 * 적재한 *뒤*에 있어, 한도의 7배 slice 에서 검사 도달 전에 힙이 소진됐다. OOM 은 Error 라 agent
 * self-correction 의 catch(Exception)마저 우회해 거부 메시지 없이 Workflow 가 즉사, 다음 시도가
 * 동일 패턴으로 재발했다.
 *
 * <p>그 사건이 남긴 주장은 <b>"행이 힙에 쌓이지 않는다"</b> 이지 "커서가 몇 행에서 멈춘다" 가
 * 아니다 — 후자는 그때 쓴 기구였고 지금은 다른 기구가 같은 주장을 지킨다. 조회에는 한도가 없어
 * 커서는 끝까지 가고, 한도는 적재 sink 가 지킨다. 그래서 streaming 쪽에서 잠그는 것은 커서 호출
 * 횟수가 아니라 <b>sink 가 받은 행</b> 과 <b>batch 하나를 넘지 않는 힙</b> 이다.
 *
 * <p>또한 Purpose: property — JDBC main-source slice 적재 streaming.
 * {@code streamFederationSlice} 가 (a) 행을 batchSize 단위로만 sink 에
 * 흘려 SqlExecutor 가 전량을 힙에 모으지 않고(bounded-heap), (b) 컬럼 소스 타입을
 * metadata 1차 타입원에서 무손실 산출(적재 타입은 {@link TypeConformanceMapper#fromCarrier}
 * 로 파생)하는지 mocked ResultSet + recording sink 로 잠근다.
 *
 * <p>캐리어 이행: {@code streamFederationSlice} 는 {@link ColumnHeader} 기반. sink 는 positional
 * {@code Object[]} 를 받고, DuckDB
 * 적재 타입 문자열은 저장하지 않고 그때그때 {@code fromCarrier} 로 파생한다.
 *
 * <p>또한 Purpose: invariant — 적재는 시간대를 지닌 컬럼의 시간대를 버리지 않는다. 드라이버가 표준 코드로
 * 보고하지 않는 컬럼(PostgreSQL {@code timestamptz}·{@code timetz}, MSSQL {@code DATETIMEOFFSET})도 vendor 타입
 * 이름으로 가려 {@code TIMESTAMPTZ}/{@code TIMETZ} 로 적재한다. 같은 식으로 vendor 이름으로만 알려지는
 * 부동소수(Oracle {@code BINARY_FLOAT}/{@code BINARY_DOUBLE})·{@code interval}(Oracle {@code INTERVALYM}/{@code INTERVALDS}
 * 포함)·{@code uuid}·{@code json} 도
 * {@code VARCHAR} 로 접히지 않고 같은 폭의 부동소수·{@code INTERVAL}·{@code UUID}·{@code JSON} 으로 적재한다.
 *
 * <p>또한 Purpose: invariant — 부호 없는 정수는 같은 폭의 부호 없는 타입으로 적재한다. 드라이버가 같은 폭의 부호 있는
 * 코드로 보고해도(MySQL·MariaDB {@code INT UNSIGNED} 등, MSSQL {@code tinyint}) 부호 있는 타입으로 적재되지 않는다.
 * DuckDB 소스의 {@code HUGEINT}·부호 없는 정수·32-bit {@code FLOAT} 도 드라이버가 미지·64-bit 코드로 보고해도 같은 폭·같은
 * 부호의 타입으로 적재된다.
 *
 * <p>또한 Purpose: boundary — 드라이버가 핸들로 주는 큰 글·이진·배열은 커서가 열린 동안 글·바이트·JSON 글로 읽혀
 * substrate 바인더가 받는 값으로 넘어간다. 핸들째 넘기면 그 컬럼 하나로 추출 전체가 실패한다.
 *
 * Rule: FED-I1, FED-I2, FED-I4, FED-I11.1
 */
class SqlExecutorFederationBoundTest {

    private static ResultSet resultSetWithRows(int totalRows) throws Exception {
        ResultSetMetaData md = mock(ResultSetMetaData.class);
        when(md.getColumnCount()).thenReturn(1);
        when(md.getColumnLabel(1)).thenReturn("product_name");
        when(md.getColumnType(1)).thenReturn(Types.VARCHAR);
        when(md.getPrecision(1)).thenReturn(0);
        when(md.getScale(1)).thenReturn(0);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getMetaData()).thenReturn(md);
        AtomicInteger cursor = new AtomicInteger();
        when(rs.next()).thenAnswer(inv -> cursor.incrementAndGet() <= totalRows);
        when(rs.getObject(anyInt())).thenReturn("v");
        return rs;
    }

    // ── streaming 적재 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("streaming 적재는 batchSize 단위로만 sink 에 흘린다 — 단일 거대 batch 없음(bounded-heap)")
    void streamingFlushesInBoundedBatches() throws Exception {
        // Given: 2500행, batch 1000 → SqlExecutor 가 전량을 힙에 모으지 않고
        // batch 단위로만 sink 에 넘기는지(우리가 통제하는 quvi-측 bounded-heap)를 잠근다.
        ResultSet rs = resultSetWithRows(2500);
        RecordingSink sink = new RecordingSink();

        long count = SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(count).isEqualTo(2500);
        assertThat(sink.openCount).isEqualTo(1);
        assertThat(sink.batchSizes).containsExactly(1000, 1000, 500);  // 단일 2500 batch 아님
        assertThat(sink.batchSizes).allMatch(n -> n <= 1000);
        assertThat(sink.total).isEqualTo(2500);
    }

    @Test
    @DisplayName("streaming 은 커서를 끝까지 돌린다 — 조회에 한도가 없어도 힙은 batch 하나")
    void streamingReadsToTheEndWithoutBound() throws Exception {
        // Given: 옛 한도(3)를 한참 넘는 행 수 — incident 의 716,760행 streaming 축소판
        ResultSet rs = resultSetWithRows(25_000);
        RecordingSink sink = new RecordingSink();

        long count = SqlExecutor.streamFederationSlice(rs, 1000, sink);

        // 조회는 전량이다 — 중간에 끊지 않는다.
        assertThat(count).isEqualTo(25_000);
        assertThat(sink.total).isEqualTo(25_000);
        // 그런데도 힙엔 batch 하나뿐이다 — incident 가 실제로 남긴 주장.
        assertThat(sink.batchSizes).allMatch(n -> n <= 1000);
    }

    @Test
    @DisplayName("streaming 적재도 컬럼 소스 타입을 metadata 1차 타입원에서 무손실 산출 — DECIMAL(38,4)")
    void streamingPreservesDecimalType() throws Exception {
        ResultSet rs = resultSetDecimal();
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(sink.openedColumns).hasSize(1);
        assertThat(sink.openedColumns.get(0).name()).isEqualTo("amount");
        // 38자리 정밀도가 DuckDB 기본 DECIMAL(18,3) 으로 절단되지 않고 보존된다 (적재 타입은 fromCarrier 파생).
        assertThat(TypeConformanceMapper.fromCarrier(sink.openedColumns.get(0))).isEqualTo("DECIMAL(38,4)");
    }

    @Test
    @DisplayName("드라이버가 TIMESTAMP 로 보고한 timestamptz 는 TIMESTAMPTZ 로 적재되고 값은 순간을 지닌다")
    void timestampReportedTimeZoneColumnLoadsAsTimestampTz() throws Exception {
        OffsetDateTime value = OffsetDateTime.parse("2026-07-01T09:00:00+09:00");
        ResultSet rs = resultSetTemporal(Types.TIMESTAMP, "timestamptz", value);
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(sink.openedColumns.get(0).type()).isEqualTo(ColumnType.TIMESTAMP_TZ);
        assertThat(TypeConformanceMapper.fromCarrier(sink.openedColumns.get(0))).isEqualTo("TIMESTAMPTZ");
        assertThat(sink.rows.get(0)[0]).isEqualTo(value);
    }

    @Test
    @DisplayName("vendor 코드(OTHER)로 보고된 DATETIMEOFFSET 도 VARCHAR 로 접히지 않고 TIMESTAMPTZ 가 된다")
    void vendorCodedTimeZoneColumnLoadsAsTimestampTz() throws Exception {
        OffsetDateTime value = OffsetDateTime.parse("2026-07-01T09:00:00+09:00");
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(resultSetTemporal(Types.OTHER, "datetimeoffset", value), 1000, sink);

        assertThat(sink.openedColumns.get(0).type()).isEqualTo(ColumnType.TIMESTAMP_TZ);
        assertThat(sink.rows.get(0)[0]).isEqualTo(value);
    }

    @Test
    @DisplayName("시간대가 없는 timestamp 는 TIMESTAMP 그대로 — 이름이 TIMESTAMP 인 컬럼을 올리지 않는다")
    void plainTimestampStaysTimestamp() throws Exception {
        ResultSet rs = resultSetTemporal(Types.TIMESTAMP, "timestamp", Timestamp.valueOf("2026-07-01 09:00:00"));
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(sink.openedColumns.get(0).type()).isEqualTo(ColumnType.TIMESTAMP);
        assertThat(sink.rows.get(0)[0]).isInstanceOf(Timestamp.class);
    }

    @Test
    @DisplayName("드라이버가 TIME 으로 보고한 timetz 는 TIMETZ 로 적재되고 값은 오프셋을 지닌 소스 표기로 읽힌다")
    void timeReportedTimeZoneColumnLoadsAsTimeTz() throws Exception {
        // getObject 는 Time 을 돌려줘 오프셋이 이미 없다 — 그 값이 실리면 시간대가 사라진다.
        ResultSet rs = resultSetNamed(Types.TIME, "timetz", Time.valueOf("12:34:56"), "12:34:56+09");
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(sink.openedColumns.get(0).type()).isEqualTo(ColumnType.TIME_TZ);
        assertThat(TypeConformanceMapper.fromCarrier(sink.openedColumns.get(0))).isEqualTo("TIMETZ");
        assertThat(sink.rows.get(0)[0]).isEqualTo("12:34:56+09");
    }

    @ParameterizedTest(name = "{0} ({1}) → {2}")
    @CsvSource({
            "BINARY_FLOAT, 100, FLOAT",
            "BINARY_DOUBLE, 101, DOUBLE",
            "interval, 1111, INTERVAL",
            "INTERVALYM, -103, INTERVAL",
            "INTERVALDS, -104, INTERVAL",
            "uuid, 1111, UUID",
            "json, 1111, JSON",
            "jsonb, 1111, JSON"})
    @DisplayName("vendor 이름으로만 알려지는 부동소수·interval·uuid·json 은 VARCHAR 로 접히지 않고 표의 적재 타입이 된다")
    void vendorNamedColumnLoadsAsListedType(String typeName, int jdbcType, String loadType) throws Exception {
        ResultSet rs = resultSetNamed(jdbcType, typeName, new Object(), "v");
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(TypeConformanceMapper.fromCarrier(sink.openedColumns.get(0))).isEqualTo(loadType);
    }

    @ParameterizedTest(name = "{0} ({1}, signed={2}) → {3}")
    @CsvSource({
            "TINYINT UNSIGNED, -6, false, UTINYINT",
            "SMALLINT UNSIGNED, 5, false, USMALLINT",
            "MEDIUMINT UNSIGNED, 4, false, UINTEGER",
            "INT UNSIGNED, 4, false, UINTEGER",
            "INTEGER UNSIGNED, -5, false, UINTEGER",
            "BIGINT UNSIGNED, -5, false, UBIGINT",
            "tinyint, -6, false, UTINYINT",
            "TINYINT, -6, true, TINYINT",
            "INT, 4, true, INTEGER"})
    @DisplayName("부호 없는 정수는 같은 폭의 부호 있는 코드로 보고돼도 부호 없는 타입으로 적재된다")
    void unsignedIntegerLoadsAsUnsignedType(String typeName, int jdbcType, boolean signed, String loadType)
            throws Exception {
        ResultSet rs = resultSetNamed(jdbcType, typeName, 200, "200");
        when(rs.getMetaData().isSigned(1)).thenReturn(signed);
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(TypeConformanceMapper.fromCarrier(sink.openedColumns.get(0))).isEqualTo(loadType);
    }

    @Test
    @DisplayName("isSigned 를 늘 false 로 답하는 DuckDB 의 TINYINT 는 부호 있는 그대로다")
    void duckDbTinyintStaysSigned() throws Exception {
        ResultSet rs = resultSetNamed(Types.TINYINT, "TINYINT", (byte) -5, "-5");
        when(rs.getMetaData().isSigned(1)).thenReturn(false);
        Connection connection = mock(Connection.class);
        DatabaseMetaData databaseMetaData = mock(DatabaseMetaData.class);
        Statement statement = mock(Statement.class);
        when(databaseMetaData.getDatabaseProductName()).thenReturn("DuckDB");
        when(connection.getMetaData()).thenReturn(databaseMetaData);
        when(statement.getConnection()).thenReturn(connection);
        when(rs.getStatement()).thenReturn(statement);
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(sink.openedColumns.get(0).type()).isEqualTo(ColumnType.TINYINT);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "1::HUGEINT, HUGEINT",
            "2::UHUGEINT, UHUGEINT",
            "3::UTINYINT, UTINYINT",
            "4::USMALLINT, USMALLINT",
            "5::UINTEGER, UINTEGER",
            "18446744073709551615::UBIGINT, UBIGINT",
            "1.5::FLOAT, FLOAT",
            "2.5::DOUBLE, DOUBLE",
            "-1::TINYINT, TINYINT"})
    @DisplayName("DuckDB 소스의 128-bit·부호 없는 정수와 32-bit FLOAT 는 같은 폭·같은 부호의 타입으로 적재된다")
    void duckDbIntegerAndFloatLoadAsDeclaredType(String expression, String loadType) throws Exception {
        // duckdb_jdbc 는 HUGEINT·부호 없는 정수를 JAVA_OBJECT, 32-bit FLOAT 를 Types.FLOAT(64-bit)로 보고한다 — 실제 드라이버로 잠근다.
        RecordingSink sink = new RecordingSink();
        try (Connection con = new DuckDBDriver().connect("jdbc:duckdb:", new Properties());
             Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT " + expression + " AS v")) {
            SqlExecutor.streamFederationSlice(rs, 1000, sink);
        }

        assertThat(TypeConformanceMapper.fromCarrier(sink.openedColumns.get(0))).isEqualTo(loadType);
    }

    @Test
    @DisplayName("시간대가 없는 time 은 TIME 그대로 — 이름이 TIME 인 컬럼을 올리지 않는다")
    void plainTimeStaysTime() throws Exception {
        ResultSet rs = resultSetNamed(Types.TIME, "time", Time.valueOf("12:34:56"), "12:34:56");
        RecordingSink sink = new RecordingSink();

        SqlExecutor.streamFederationSlice(rs, 1000, sink);

        assertThat(sink.openedColumns.get(0).type()).isEqualTo(ColumnType.TIME);
        assertThat(sink.rows.get(0)[0]).isInstanceOf(Time.class);
    }

    @Test
    @DisplayName("드라이버가 핸들로 주는 CLOB·BLOB·배열은 글·바이트·JSON 글로 읽혀 substrate 에 실린다")
    void largeObjectAndArrayHandlesLoadAsValues() throws Exception {
        String sql = """
                SELECT CAST('긴 글' AS CLOB) AS c, CAST('' AS CLOB) AS ce, CAST(NULL AS CLOB) AS cn,
                       CAST(X'00FF10' AS BLOB) AS b, CAST(NULL AS BLOB) AS bn,
                       ARRAY[1, NULL, 3] AS ints, ARRAY['a"b', 'c'] AS texts,
                       ARRAY[DATE '2026-07-01'] AS dates, ARRAY[ARRAY[1.50, 2.25], ARRAY[3.00]] AS nested,
                       CAST(NULL AS INTEGER ARRAY) AS an
                """;
        FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry());
        try (Connection con = DriverManager.getConnection("jdbc:h2:mem:");
             Statement st = con.createStatement();
             ResultSet rs = st.executeQuery(sql);
             FederationSliceSink sink = substrate.openSliceSink("wf-lob", "t_lob")) {
            SqlExecutor.streamFederationSlice(rs, 1000, sink);

            SqlResult loaded = substrate.query("wf-lob", "SELECT c, ce, cn, hex(b) AS b, typeof(b) AS bt, bn, ints, texts,"
                    + " dates, nested, an FROM t_lob");
            assertThat(loaded.rows()).hasSize(1);
            assertThat(loaded.rows().get(0)).containsExactly("긴 글", "", null, "00FF10", "BLOB", null,
                    "[1,null,3]", "[\"a\\\"b\",\"c\"]", "[\"2026-07-01\"]", "[[1.50,2.25],[3.00]]", null);
        } finally {
            substrate.shutdown();
        }
    }

    @Test
    @DisplayName("timestamptz 배열의 원소는 순간(UTC)으로, 시간대 없는 timestamp 배열의 원소는 벽시계로 실린다")
    void timestampArrayKeepsTimeZoneOnlyWhenItHasOne() throws Exception {
        Timestamp value = Timestamp.from(Instant.parse("2026-07-01T00:00:00Z"));

        assertThat(loadedArray("timestamptz", value)).isEqualTo("[\"2026-07-01T00:00:00Z\"]");
        assertThat(loadedArray("timestamp", value)).isEqualTo("[\"" + value.toLocalDateTime() + "\"]");
    }

    @Test
    @DisplayName("배열 원소가 CLOB·구조체면 객체 이름이 아니라 그 값이 실린다")
    void arrayOfHandlesLoadsTheirValues() throws Exception {
        Clob clob = mock(Clob.class);
        when(clob.getCharacterStream()).thenReturn(new StringReader("긴 글"));
        Struct struct = mock(Struct.class);
        when(struct.getAttributes()).thenReturn(new Object[]{1, "a"});

        assertThat(loadedArray("ANY", clob, struct)).isEqualTo("[\"긴 글\",[1,\"a\"]]");
    }

    private static Object loadedArray(String elementType, Object... elements) throws Exception {
        Array array = mock(Array.class);
        when(array.getBaseType()).thenReturn(Types.TIMESTAMP);
        when(array.getBaseTypeName()).thenReturn(elementType);
        when(array.getArray()).thenReturn(elements);
        RecordingSink sink = new RecordingSink();
        SqlExecutor.streamFederationSlice(resultSetNamed(Types.ARRAY, "_" + elementType, array, null), 1000, sink);
        return sink.rows.get(0)[0];
    }

    private static ResultSet resultSetNamed(int jdbcType, String typeName, Object value, String text)
            throws Exception {
        ResultSet rs = resultSetTemporal(jdbcType, typeName, value);
        when(rs.getString(anyInt())).thenReturn(text);
        return rs;
    }

    private static ResultSet resultSetTemporal(int jdbcType, String typeName, Object value) throws Exception {
        ResultSetMetaData md = mock(ResultSetMetaData.class);
        when(md.getColumnCount()).thenReturn(1);
        when(md.getColumnLabel(1)).thenReturn("created_at");
        when(md.getColumnType(1)).thenReturn(jdbcType);
        when(md.getColumnTypeName(1)).thenReturn(typeName);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getMetaData()).thenReturn(md);
        AtomicInteger cursor = new AtomicInteger();
        when(rs.next()).thenAnswer(inv -> cursor.incrementAndGet() <= 1);
        when(rs.getObject(anyInt())).thenReturn(value);
        when(rs.getObject(anyInt(), eq(OffsetDateTime.class))).thenReturn(value instanceof OffsetDateTime o ? o : null);
        return rs;
    }

    private static ResultSet resultSetDecimal() throws Exception {
        ResultSetMetaData md = mock(ResultSetMetaData.class);
        when(md.getColumnCount()).thenReturn(1);
        when(md.getColumnLabel(1)).thenReturn("amount");
        when(md.getColumnType(1)).thenReturn(Types.DECIMAL);
        when(md.getPrecision(1)).thenReturn(38);
        when(md.getScale(1)).thenReturn(4);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getMetaData()).thenReturn(md);
        AtomicInteger cursor = new AtomicInteger();
        when(rs.next()).thenAnswer(inv -> cursor.incrementAndGet() <= 1);
        when(rs.getObject(anyInt())).thenReturn(new BigDecimal("1.2345"));
        return rs;
    }

    /** accept 마다 batch 크기를 기록하는 fake sink — 전량 힙 보유 없이 batch 단위로 흐르는지 검증용. */
    private static final class RecordingSink implements FederationSliceSink {
        private List<ColumnHeader> openedColumns;
        private final List<Integer> batchSizes = new ArrayList<>();
        private int openCount = 0;
        private long total = 0;
        private final List<Object[]> rows = new ArrayList<>();

        @Override
        public void open(List<ColumnHeader> columns) {
            openCount++;
            openedColumns = columns;
        }

        @Override
        public void accept(List<Object[]> batch) {
            batchSizes.add(batch.size());
            total += batch.size();
            rows.addAll(batch);
        }

        @Override
        public void close() {
        }
    }
}
