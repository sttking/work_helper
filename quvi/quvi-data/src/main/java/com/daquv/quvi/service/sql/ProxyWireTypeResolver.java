package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbType;
import com.google.cloud.bigquery.LegacySQLTypeName;
import com.google.cloud.bigquery.StandardSQLTypeName;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * custom wire 의 {@code columns[].type} 을 {@link ColumnType} 으로 해석하는 <b>단일 지점</b>
 * ({@link ProxyService} 전용). 네 가지 표기법을 병행 수용한다:
 *
 * <ol>
 *   <li><b>캐리어 토큰</b> (`"VARCHAR"`, `"TIMESTAMP_TZ"`) — 계약 정본.</li>
 *   <li><b>{@link Types} 숫자 코드</b> (`93`, `-9`) — {@code getColumnType()} 을 그대로 실을 때. <b>JSON 숫자일 때만</b>이다 —
 *       숫자만 든 JSON 문자열(`"93"`)은 어느 표에도 없는 토큰이라 접힌다(gateway 의 계약 밖 표기가 warn 으로 드러나야 한다).</li>
 *   <li><b>{@link Types} 상수 이름</b> (`"TIMESTAMP_WITH_TIMEZONE"`) — 2와 같은 신호의 다른 표기법.</li>
 *   <li><b>벤더 원문명</b> (`"VARCHAR2"`, `"INT4"`, `"TINYTEXT"`) — {@code getColumnTypeName()} 계열.</li>
 * </ol>
 *
 * <h2>벤더 표의 출처 — 사람이 옮겨적지 않았다</h2>
 * ORACLE / POSTGRESQL / MYSQL / MSSQL / CUBRID 표는 <b>JDBC 드라이버 안의 표를 리플렉션으로
 * 추출</b>한 것이다 (ojdbc11 23.7 {@code oracle.jdbc.OracleType} / postgresql 42.7.11
 * {@code TypeInfoCache.types} / mysql-connector-j 9.2.0 {@code com.mysql.cj.MysqlType} /
 * mssql-jdbc 12.10.2 {@code SSType} / cubrid-jdbc 11.3.2 {@code UUType} × {@code CUBRIDResultSetMetaData}).
 * 드라이버가 {@code ResultSetMetaData.getColumnType()} 에서 실제로 쓰는 표이므로, 이 매핑은
 * <b>JDBC 직결 경로와 정의상 일치</b>한다. 문서를 읽고 손으로 옮긴 표는 그 사본 자체가 오분류원이 되므로
 * 쓰지 않았다. 각 항목 뒤 {@code // Types.X(n)} 주석이 드라이버가 보고한 코드이며, 드라이버가
 * {@link Types} 로 매핑하지 않는 항목(벤더 고유 코드)만 사람이 판정하고 그 자리에 근거를 적었다.
 *
 * <p>BIGQUERY 는 SDK 가 타입 코드를 보고하지 않아 뽑을 표가 없다. 이름은 SDK 의 {@code StandardSQLTypeName}·
 * {@code LegacySQLTypeName} 을 실행 시점에 읽고, 매핑은 BigQuery 직결 경로의 {@code BigQueryService#columnTypeOf}
 * 를 그대로 불러 만든다 — 직결 경로와 정의상 일치하는 것은 같지만 근거가 드라이버가 아니라 그 함수다.
 *
 * <p>⚠️ 드라이버를 올릴 때 이 표가 자동으로 따라오지는 않는다. 표와 드라이버가 갈렸는지는
 * 위 클래스들을 리플렉션으로 읽어 {@code ColumnType.fromJdbc} 결과와 대조하면 확인할 수 있다.
 *
 * <p>DB2 / SNOWFLAKE / DATABRICKS / REDSHIFT / SYBASE / SAP_IQ 는 <b>벤더 문서 기반이며 미검증</b>이다 — 해당 표에
 * 그렇게 표시해 두었다. SNOWFLAKE 는 드라이버를 번들했지만 표를 아직 그 드라이버로 다시 뽑지 않았고, 나머지는
 * quvi-data 가 드라이버를 번들하지 않는다. 드라이버가 확보되면 같은 스크립트로 교체할 것.
 *
 * <p>DUCKDB 표는 새로 만들지 않고 {@link ColumnType#duckDbTokens()} 를 공유한다 — federation
 * substrate 가 DuckDB 응답으로 이미 검증한 표라 여기서 옮겨적으면 사본 자체가 오분류원이 된다.
 *
 * <h2>어휘 충돌 — 이 클래스가 존재하는 진짜 이유</h2>
 * 벤더 원문명 중에는 <b>캐리어 토큰과 철자가 같은데 뜻이 다른</b> 것들이 있다. 이건 표를 잘 만들어도
 * 풀리지 않는다 — 충돌이 <i>dialect 간</i>이 아니라 <i>어휘 간</i>이기 때문이다:
 *
 * <table border="1">
 *   <caption>실측으로 확인된 충돌</caption>
 *   <tr><th>dialect</th><th>토큰</th><th>캐리어 해석</th><th>벤더 해석</th></tr>
 *   <tr><td>MSSQL</td><td>{@code TIMESTAMP}</td><td>시각</td><td><b>행 version 바이너리</b>(드라이버: BINARY)</td></tr>
 *   <tr><td>BIGQUERY</td><td>{@code TIMESTAMP}</td><td>시각(TZ 없음)</td><td>UTC instant → {@code TIMESTAMP_TZ}</td></tr>
 *   <tr><td>DATABRICKS</td><td>{@code TIMESTAMP}</td><td>시각(TZ 없음)</td><td>instant → {@code TIMESTAMP_TZ}</td></tr>
 *   <tr><td>MYSQL</td><td>{@code BLOB}</td><td>{@code BLOB}</td><td>드라이버: LONGVARBINARY → {@code BINARY}</td></tr>
 *   <tr><td>SNOWFLAKE</td><td>{@code REAL}</td><td>32-bit</td><td>64-bit → {@code DOUBLE}</td></tr>
 *   <tr><td>DUCKDB</td><td>{@code FLOAT}</td><td>64-bit({@code Types.FLOAT})</td><td>32-bit → {@code REAL}</td></tr>
 *   <tr><td>ORACLE</td><td>{@code DATE}</td><td>날짜만</td><td>날짜+시각 → {@code TIMESTAMP}</td></tr>
 * </table>
 *
 * <p>같은 DbSource 에서 같은 글자가 왔을 때 어느 쪽인지 알려면 <b>gateway 가 밝혀야 한다</b> —
 * 응답 {@code meta.typeVocabulary} ({@link TypeVocabulary}). 그래서 이 클래스는 <b>어휘를 인자로 받는다</b>.
 * 선언이 없으면({@link TypeVocabulary#AUTO}) <b>캐리어 해석을 우선</b>한다 —
 * 모르는 상태에서 벤더 해석으로 넘어가면 계약을 지킨 gateway 를 깨뜨리기 때문이다.
 * 유일한 예외가 Oracle {@code DATE} 인데, Oracle 에는 날짜-only 타입이 <b>아예 없어</b> 두 해석이
 * 충돌할 수 없어서다({@link #VENDOR_PRIORITY_TOKENS}).
 *
 * <h2>sunset</h2>
 * 벤더 표({@link #VENDOR_TYPES}, {@link #VENDOR_PRIORITY_TOKENS})와 {@link #resolve} 의 벤더 단계만
 * 지우면 제거가 끝난다. 캐리어 토큰·숫자 코드·JDBC 이름은 영구다. {@code ColumnType}/{@code SqlResult}/
 * {@code reviveValue} 는 벤더 어휘를 모른다.
 */
final class ProxyWireTypeResolver {

    private ProxyWireTypeResolver() {
    }

    /**
     * gateway 가 {@code columns[].type} 을 어느 어휘로 채웠는지 — 응답 {@code meta.typeVocabulary}
     * 어휘 충돌 토큰(위 표)을 가르는 <b>유일한 신호</b>다.
     */
    enum TypeVocabulary {
        /** 선언 없음 — 캐리어 우선의 관용 해석. */
        AUTO,
        /**
         * <b>표준 어휘</b> — 캐리어 토큰 19개 또는 {@code java.sql.Types} 숫자 코드·상수 이름.
         *
         * <p>이 둘을 <b>한 값으로 묶는다.</b> 캐리어 토큰 19개 중 17개는 {@code Types} 상수와 철자가
         * 같고, 겹치는 모든 이름에서 두 표가 <b>같은 답</b>을 내기 때문이다({@link #WIRE_TYPES} 와
         * {@link #JDBC_TYPE_NAMES} 는 어긋나지 않는다 — 테스트가 전량 대조로 잠근다). 나눠 봐야
         * 판정이 달라지는 입력이 하나도 없으므로 값만 둘이고 하는 일은 하나가 된다.
         * 숫자 코드는 애초에 어휘와 무관하게 최우선이라 선언이 필요 없다.
         */
        CARRIER,
        /** {@code getColumnTypeName()} 벤더 원문명. 유일하게 판정을 실제로 바꾸는 선언이다. */
        NATIVE;

        /** wire 문자열 → enum. 미지 값/null 은 {@link #AUTO}. */
        static TypeVocabulary from(Object raw) {
            if (raw == null) {
                return AUTO;
            }
            switch (String.valueOf(raw).trim().toUpperCase(Locale.ROOT)) {
                case "CARRIER":
                // gateway 작성자가 자연스럽게 쓸 만한 철자 — CARRIER 와 동의어로 받는다.
                // AUTO 로 흘리면 벤더 표 fallback 이 살아나 선언 의도와 다르게 동작한다.
                case "JDBC":
                    return CARRIER;
                case "NATIVE":
                    return NATIVE;
                default:
                    return AUTO;
            }
        }
    }

    /** 파라미터 구간 `(...)` — 토큰 정규화에서 제거한다. */
    private static final Pattern TYPE_PARAMS = Pattern.compile("\\([^)]*\\)");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    /**
     * 캐리어 토큰 → {@link ColumnType}. 계약을 지키는 gateway 는 이 표에서 끝난다.
     * wire 토큰은 DuckDB alias 가 아니라 캐리어 어휘의 부분집합이므로 {@code fromDuckDbToken} 이 아닌
     * 이 직접 매핑을 쓴다.
     */
    private static final Map<String, ColumnType> WIRE_TYPES = Map.ofEntries(
            Map.entry("BOOLEAN", ColumnType.BOOLEAN),
            Map.entry("TINYINT", ColumnType.TINYINT),
            Map.entry("SMALLINT", ColumnType.SMALLINT),
            Map.entry("INTEGER", ColumnType.INTEGER),
            Map.entry("BIGINT", ColumnType.BIGINT),
            Map.entry("DECIMAL", ColumnType.DECIMAL),
            Map.entry("REAL", ColumnType.REAL),
            Map.entry("DOUBLE", ColumnType.DOUBLE),
            Map.entry("CHAR", ColumnType.CHAR),
            Map.entry("VARCHAR", ColumnType.VARCHAR),
            Map.entry("CLOB", ColumnType.CLOB),
            Map.entry("BINARY", ColumnType.BINARY),
            Map.entry("BLOB", ColumnType.BLOB),
            Map.entry("DATE", ColumnType.DATE),
            Map.entry("TIME", ColumnType.TIME),
            Map.entry("TIME_TZ", ColumnType.TIME_TZ),
            Map.entry("TIMESTAMP", ColumnType.TIMESTAMP),
            Map.entry("TIMESTAMP_TZ", ColumnType.TIMESTAMP_TZ),
            Map.entry("OTHER", ColumnType.OTHER));

    /**
     * <b>어휘 선언이 없어도({@link TypeVocabulary#AUTO}) 캐리어 토큰보다 먼저</b> 보는 벤더 토큰.
     * 여기 등재된 토큰은 <i>계약을 지키는</i> gateway 의 해석까지 덮으므로 <b>두 해석이 충돌할 수 없는
     * 경우에만</b> 넣는다.
     *
     * <p>Oracle {@code DATE} 는 <b>항상 시분초를 포함</b>하며 Oracle 에는 날짜-only 타입이 아예 없다.
     * Oracle JDBC 도 기본값({@code oracle.jdbc.mapDateToTimestamp=true}, 11g 이후)에서 DATE 컬럼의
     * {@code getColumnType()} 으로 {@code TIMESTAMP}(93)를 돌려준다 — 즉 JDBC 직결 경로도 이미
     * {@code TIMESTAMP} 로 읽는다. 여기서 승격해야 두 경로가 같아진다.
     *
     * <p>⚠️ MSSQL/BigQuery/Databricks 의 {@code TIMESTAMP}, MySQL 의 {@code BLOB}, Snowflake 의
     * {@code REAL} 은 <b>여기 넣으면 안 된다</b> — 캐리어 해석도 유효해서 선언 없이는 못 가른다.
     * 그 항목들은 {@link #VENDOR_TYPES} 에만 있고 {@code NATIVE} 선언이 있을 때만 이긴다.
     */
    private static final Map<DbType, Map<String, ColumnType>> VENDOR_PRIORITY_TOKENS = Map.of(
            DbType.ORACLE, Map.of("DATE", ColumnType.TIMESTAMP),
            // Tibero 의 DATE 도 Oracle 과 같이 시분초를 든다 — 날짜-only 타입이 따로 없다.
            DbType.TIBERO, Map.of("DATE", ColumnType.TIMESTAMP));

    /**
     * 벤더 원문 타입명 → 캐리어 어휘. dialect 별 표.
     *
     * <p>여기 <b>없는</b> 벤더 타입(Oracle 의 {@code SDO_*}/{@code ORD*}/{@code SI_*} 공간·미디어형 등)은
     * 의도적으로 뺐다 — 어차피 {@code OTHER} 인데 표만 부풀고, 표에 없으면 warn 이 떠서 오히려 관측된다.
     */
    /*
     * ⚠️ Map.of 로 되돌리지 말 것. dialect 가 10 = Map.of 의 최대 쌍 수인데, 값이 또 중첩 제네릭
     * (Map.ofEntries(...))이라 전체 컴파일(Lombok 라운드 포함)에서 javac 타입추론이
     * "inference variable K has incompatible bounds" 로 터졌다(2026-07-30, 파일 단독 컴파일은 통과 —
     * 배치에 따라 재현되는 종류다). ofEntries 는 varargs 라 그 한계가 없다.
     */
    private static final Map<DbType, Map<String, ColumnType>> VENDOR_TYPES = Map.ofEntries(

            // ── ORACLE ─ 드라이버 실측 (ojdbc11 23.7, oracle.jdbc.OracleType) ─────────────────
            Map.entry(DbType.ORACLE, oracleTypes()),
            Map.entry(DbType.TIBERO, oracleTypes()),                  // Tibero 는 Oracle 표를 공유

            // ── POSTGRESQL ─ 드라이버 실측 (postgresql 42.7.11, TypeInfoCache.types) ──────────
            Map.entry(DbType.POSTGRESQL, postgresTypes()),

            // ── REDSHIFT ─ PG 표 + Redshift 고유형. 드라이버 미확보(문서 기반, 미검증) ────────
            Map.entry(DbType.REDSHIFT, redshiftTypes()),

            // ── MYSQL ─ 드라이버 실측 (mysql-connector-j 9.2.0, com.mysql.cj.MysqlType) ───────
            Map.entry(DbType.MYSQL, mysqlTypes()),
            Map.entry(DbType.MARIA, mysqlTypes()),                    // MariaDB 는 MySQL 표를 공유

            // ── DUCKDB ─ 적재 substrate 가 이미 쓰는 표를 그대로 공유한다. 그 표는 DuckDB 가 실제로
            //    뱉는 타입 이름으로 만들어져 있어 여기서 다시 옮겨적으면 사본이 오분류원이 된다.
            //    ⚠️ DuckDB 의 FLOAT 는 32-bit 라 Types.FLOAT(64-bit) 와 뜻이 갈리지만, 캐리어/JDBC
            //    해석도 유효하므로 VENDOR_PRIORITY_TOKENS 에 넣지 않는다 — Snowflake REAL 과 같은 처지다.
            Map.entry(DbType.DUCKDB, ColumnType.duckDbTokens()),

            // ── MSSQL ─ 드라이버 실측 (mssql-jdbc 12.10.2, SSType) ───────────────────────────
            Map.entry(DbType.MSSQL, Map.ofEntries(
                    Map.entry("TINYINT", ColumnType.TINYINT),         // Types.TINYINT(-6)
                    Map.entry("BIT", ColumnType.BOOLEAN),             // Types.BIT(-7)
                    Map.entry("SMALLINT", ColumnType.SMALLINT),       // Types.SMALLINT(5)
                    Map.entry("INT", ColumnType.INTEGER),             // Types.INTEGER(4)
                    Map.entry("BIGINT", ColumnType.BIGINT),           // Types.BIGINT(-5)
                    Map.entry("FLOAT", ColumnType.DOUBLE),            // Types.DOUBLE(8) — MSSQL FLOAT 는 64-bit
                    Map.entry("REAL", ColumnType.REAL),               // Types.REAL(7)
                    Map.entry("DATE", ColumnType.DATE),               // Types.DATE(91)
                    Map.entry("TIME", ColumnType.TIME),               // Types.TIME(92)
                    Map.entry("DATETIME2", ColumnType.TIMESTAMP),     // Types.TIMESTAMP(93)
                    Map.entry("CHAR", ColumnType.CHAR),               // Types.CHAR(1)
                    Map.entry("VARCHAR", ColumnType.VARCHAR),         // Types.VARCHAR(12)
                    Map.entry("TEXT", ColumnType.VARCHAR),            // Types.LONGVARCHAR(-1)
                    Map.entry("NCHAR", ColumnType.CHAR),              // Types.NCHAR(-15)
                    Map.entry("NVARCHAR", ColumnType.VARCHAR),        // Types.NVARCHAR(-9)
                    Map.entry("NTEXT", ColumnType.VARCHAR),           // Types.LONGNVARCHAR(-16)
                    Map.entry("XML", ColumnType.VARCHAR),             // Types.LONGNVARCHAR(-16)
                    Map.entry("BINARY", ColumnType.BINARY),           // Types.BINARY(-2)
                    Map.entry("VARBINARY", ColumnType.BINARY),        // Types.VARBINARY(-3)
                    Map.entry("IMAGE", ColumnType.BINARY),            // Types.LONGVARBINARY(-4)
                    Map.entry("UDT", ColumnType.BINARY),              // Types.VARBINARY(-3)
                    Map.entry("DECIMAL", ColumnType.DECIMAL),         // Types.DECIMAL(3)
                    Map.entry("NUMERIC", ColumnType.DECIMAL),         // Types.NUMERIC(2)
                    // ★ MSSQL TIMESTAMP = rowversion(8바이트 행 version). 시각이 아니다 — 드라이버도 BINARY.
                    Map.entry("TIMESTAMP", ColumnType.BINARY),        // Types.BINARY(-2)
                    Map.entry("ROWVERSION", ColumnType.BINARY),       // TIMESTAMP 의 권장 별칭
                    // 아래는 드라이버가 MS 고유 코드를 쓰는 항목 — 사람이 판정
                    Map.entry("DATETIME", ColumnType.TIMESTAMP),      // MS -151
                    Map.entry("SMALLDATETIME", ColumnType.TIMESTAMP), // MS -150
                    Map.entry("DATETIMEOFFSET", ColumnType.TIMESTAMP_TZ),  // MS -155
                    Map.entry("MONEY", ColumnType.DECIMAL),           // MS -148 (고정 소수 4자리)
                    Map.entry("SMALLMONEY", ColumnType.DECIMAL),      // MS -146
                    Map.entry("UNIQUEIDENTIFIER", ColumnType.UUID),   // MS -145
                    Map.entry("SQL_VARIANT", ColumnType.OTHER),       // MS -156
                    Map.entry("GEOMETRY", ColumnType.OTHER),          // MS -157
                    Map.entry("GEOGRAPHY", ColumnType.OTHER))),      // MS -158

            // ── BIGQUERY ─ 이름은 SDK 에서 읽고, 매핑은 직결 경로(BigQueryService#columnTypeOf)를 부른다 ──
            Map.entry(DbType.BIGQUERY, bigQueryTypes()),

            // ── DB2 ─ 벤더 문서 기반. dialect-it leg 가 심은 컬럼의 타입명만 실측된다 ──────────
            Map.entry(DbType.DB2, Map.ofEntries(
                    Map.entry("SMALLINT", ColumnType.SMALLINT),
                    Map.entry("INTEGER", ColumnType.INTEGER),
                    Map.entry("BIGINT", ColumnType.BIGINT),
                    Map.entry("DECIMAL", ColumnType.DECIMAL),
                    Map.entry("NUMERIC", ColumnType.DECIMAL),
                    Map.entry("DECFLOAT", ColumnType.DECIMAL),
                    Map.entry("REAL", ColumnType.REAL),
                    Map.entry("DOUBLE", ColumnType.DOUBLE),
                    Map.entry("CHARACTER", ColumnType.CHAR),
                    Map.entry("GRAPHIC", ColumnType.CHAR),            // 고정폭 유니코드
                    Map.entry("VARGRAPHIC", ColumnType.VARCHAR),
                    Map.entry("LONG VARCHAR", ColumnType.VARCHAR),
                    Map.entry("LONG VARGRAPHIC", ColumnType.VARCHAR),
                    Map.entry("DBCLOB", ColumnType.CLOB),
                    Map.entry("XML", ColumnType.OTHER),
                    Map.entry("ROWID", ColumnType.OTHER))),

            // ── CLICKHOUSE ─ 벤더 문서 기반. dialect-it leg 가 심은 컬럼의 타입명만 실측된다 ──
            // 폭과 부호가 이름에 박혀 있는 방언이라 어림이 필요 없다 — unsigned 도 제 폭 그대로 담는다.
            Map.entry(DbType.CLICKHOUSE, Map.ofEntries(
                    Map.entry("INT8", ColumnType.TINYINT),
                    Map.entry("INT16", ColumnType.SMALLINT),
                    Map.entry("INT32", ColumnType.INTEGER),
                    Map.entry("INT64", ColumnType.BIGINT),
                    Map.entry("INT128", ColumnType.HUGEINT),
                    Map.entry("UINT8", ColumnType.UTINYINT),
                    Map.entry("UINT16", ColumnType.USMALLINT),
                    Map.entry("UINT32", ColumnType.UINTEGER),
                    Map.entry("UINT64", ColumnType.UBIGINT),
                    Map.entry("UINT128", ColumnType.UHUGEINT),
                    Map.entry("FLOAT32", ColumnType.REAL),
                    Map.entry("FLOAT64", ColumnType.DOUBLE),
                    Map.entry("DECIMAL", ColumnType.DECIMAL),
                    // 길이가 없는 문자열이 기본형이다 — CHAR 로 접으면 고정폭으로 잘린다.
                    Map.entry("STRING", ColumnType.VARCHAR),
                    Map.entry("FIXEDSTRING", ColumnType.CHAR),
                    Map.entry("UUID", ColumnType.UUID),
                    Map.entry("DATE", ColumnType.DATE),
                    Map.entry("DATE32", ColumnType.DATE),
                    Map.entry("DATETIME", ColumnType.TIMESTAMP),
                    Map.entry("DATETIME64", ColumnType.TIMESTAMP),
                    Map.entry("BOOL", ColumnType.BOOLEAN),
                    Map.entry("ARRAY", ColumnType.LIST),
                    Map.entry("TUPLE", ColumnType.STRUCT),
                    Map.entry("MAP", ColumnType.MAP))),

            // ── CUBRID ─ 드라이버 실측 (cubrid-jdbc 11.3.2, UUType × CUBRIDResultSetMetaData) ──
            //    이름은 카탈로그({@code db_attribute.data_type})가 아니라 <b>드라이버가 보고하는</b> 것을
            //    정본으로 삼고, 둘이 갈리는 자리만 양쪽을 담는다(STRING·DECIMAL·SHORT·INT·VARNCHAR·
            //    VARBIT) — gateway 가 어느 쪽을 실어 보낼지 우리가 정하지 못한다.
            Map.entry(DbType.CUBRID, Map.ofEntries(
                    Map.entry("SHORT", ColumnType.SMALLINT),          // 카탈로그 철자
                    Map.entry("SMALLINT", ColumnType.SMALLINT),       // Types.SMALLINT(5)
                    Map.entry("INT", ColumnType.INTEGER),             // 카탈로그 철자
                    Map.entry("INTEGER", ColumnType.INTEGER),         // Types.INTEGER(4)
                    Map.entry("BIGINT", ColumnType.BIGINT),           // Types.BIGINT(-5)
                    Map.entry("NUMERIC", ColumnType.DECIMAL),         // Types.NUMERIC(2)
                    Map.entry("DECIMAL", ColumnType.DECIMAL),         // 카탈로그 철자 — 드라이버는 NUMERIC 으로 보고한다
                    // CUBRID 의 FLOAT 는 32-bit 인데 드라이버는 Types.FLOAT(7, 64-bit) 로 보고한다.
                    // DuckDB FLOAT·Snowflake REAL 과 같은 처지라 VENDOR_PRIORITY_TOKENS 에는 넣지 않는다.
                    Map.entry("FLOAT", ColumnType.REAL),
                    Map.entry("DOUBLE", ColumnType.DOUBLE),           // Types.DOUBLE(8)
                    // 통화형. 드라이버가 Types.DOUBLE(8) 로 보고하고 저장도 double 이다 —
                    // DECIMAL 로 접으면 없는 정확도를 약속한다.
                    Map.entry("MONETARY", ColumnType.DOUBLE),
                    Map.entry("CHAR", ColumnType.CHAR),               // Types.CHAR(1)
                    Map.entry("NCHAR", ColumnType.CHAR),              // Types.CHAR(1)
                    Map.entry("VARCHAR", ColumnType.VARCHAR),         // Types.VARCHAR(12)
                    Map.entry("NCHAR VARYING", ColumnType.VARCHAR),   // Types.VARCHAR(12)
                    Map.entry("VARNCHAR", ColumnType.VARCHAR),        // 카탈로그 철자
                    // STRING 은 VARCHAR 최대 길이의 별칭이라 고정폭이 아니다. 드라이버는 VARCHAR 로
                    // 보고하고 카탈로그는 STRING 으로 든다.
                    Map.entry("STRING", ColumnType.VARCHAR),
                    // 열거형의 저장값은 문자열이다 — 드라이버도 Types.VARCHAR(12) 로 보고한다.
                    Map.entry("ENUM", ColumnType.VARCHAR),
                    Map.entry("BIT", ColumnType.BINARY),              // Types.BINARY(-2)
                    Map.entry("BIT VARYING", ColumnType.BINARY),      // Types.VARBINARY(-3)
                    Map.entry("VARBIT", ColumnType.BINARY),           // 카탈로그 철자
                    Map.entry("BLOB", ColumnType.BLOB),               // Types.BLOB(2004)
                    Map.entry("CLOB", ColumnType.CLOB),               // Types.CLOB(2005)
                    Map.entry("DATE", ColumnType.DATE),               // Types.DATE(91)
                    Map.entry("TIME", ColumnType.TIME),               // Types.TIME(92)
                    // TIMESTAMP 는 초 정밀도, DATETIME 은 밀리초 정밀도. 둘 다 Types.TIMESTAMP(93).
                    Map.entry("TIMESTAMP", ColumnType.TIMESTAMP),
                    Map.entry("DATETIME", ColumnType.TIMESTAMP),
                    // ⚠️ TZ/LTZ 넷은 서버에서 시간대를 드는 값인데 드라이버가 TIMESTAMP_WITH_TIMEZONE
                    // 이 아니라 Types.TIMESTAMP(93) 로 보고한다 — 즉 <b>JDBC 직결 경로가 이미 오프셋을
                    // 버린다</b>. 여기서 TIMESTAMP_TZ 로 올리면 같은 컬럼이 직결에서는 TIMESTAMP,
                    // 위임에서는 TIMESTAMP_TZ 로 읽혀 경로마다 답이 갈린다. 두 경로를 같게 두는 쪽을
                    // 고른다 — 올릴 거라면 직결 경로와 함께 올려야 한다.
                    Map.entry("TIMESTAMPTZ", ColumnType.TIMESTAMP),
                    Map.entry("TIMESTAMPLTZ", ColumnType.TIMESTAMP),
                    Map.entry("DATETIMETZ", ColumnType.TIMESTAMP),
                    Map.entry("DATETIMELTZ", ColumnType.TIMESTAMP),
                    // 드라이버는 Types.VARCHAR(12) 로 보고하지만 이름이 JSON 이라 가를 수 있다.
                    Map.entry("JSON", ColumnType.JSON),
                    // 집합형 셋은 순서·중복 규칙만 다르고 캐리어에서는 다 목록이다. 드라이버는
                    // Types.OTHER(1111) 로 보고한다 — 이름이 있을 때만 목록으로 읽힌다.
                    Map.entry("SET", ColumnType.LIST),
                    Map.entry("MULTISET", ColumnType.LIST),
                    Map.entry("SEQUENCE", ColumnType.LIST))),

            // ── SYBASE(ASE) ─ 드라이버 미확보. 벤더 문서 기반, 미검증 ────────────────────────
            Map.entry(DbType.SYBASE, Map.ofEntries(
                    Map.entry("TINYINT", ColumnType.TINYINT),
                    Map.entry("SMALLINT", ColumnType.SMALLINT),
                    Map.entry("INT", ColumnType.INTEGER),
                    Map.entry("INTEGER", ColumnType.INTEGER),
                    Map.entry("BIGINT", ColumnType.BIGINT),
                    // unsigned 는 한 단계 넓은 부호형에 담는다 — 같은 폭의 부호형은 상위 절반을 못 담는다
                    Map.entry("UNSIGNED SMALLINT", ColumnType.INTEGER),
                    Map.entry("UNSIGNED INT", ColumnType.BIGINT),
                    Map.entry("UNSIGNED BIGINT", ColumnType.DECIMAL),
                    Map.entry("DECIMAL", ColumnType.DECIMAL),
                    Map.entry("NUMERIC", ColumnType.DECIMAL),
                    Map.entry("MONEY", ColumnType.DECIMAL),
                    Map.entry("SMALLMONEY", ColumnType.DECIMAL),
                    Map.entry("FLOAT", ColumnType.DOUBLE),            // 기본 8바이트
                    Map.entry("DOUBLE PRECISION", ColumnType.DOUBLE),
                    Map.entry("REAL", ColumnType.REAL),
                    Map.entry("BIT", ColumnType.BOOLEAN),
                    Map.entry("DATE", ColumnType.DATE),
                    Map.entry("TIME", ColumnType.TIME),
                    Map.entry("BIGTIME", ColumnType.TIME),
                    Map.entry("DATETIME", ColumnType.TIMESTAMP),
                    Map.entry("SMALLDATETIME", ColumnType.TIMESTAMP),
                    Map.entry("BIGDATETIME", ColumnType.TIMESTAMP),
                    Map.entry("CHAR", ColumnType.CHAR),
                    Map.entry("NCHAR", ColumnType.CHAR),
                    Map.entry("UNICHAR", ColumnType.CHAR),
                    Map.entry("VARCHAR", ColumnType.VARCHAR),
                    Map.entry("NVARCHAR", ColumnType.VARCHAR),
                    Map.entry("UNIVARCHAR", ColumnType.VARCHAR),
                    Map.entry("SYSNAME", ColumnType.VARCHAR),
                    Map.entry("LONGSYSNAME", ColumnType.VARCHAR),
                    Map.entry("TEXT", ColumnType.VARCHAR),
                    Map.entry("UNITEXT", ColumnType.VARCHAR),
                    Map.entry("BINARY", ColumnType.BINARY),
                    Map.entry("VARBINARY", ColumnType.BINARY),
                    Map.entry("IMAGE", ColumnType.BINARY),
                    // ★ MSSQL 과 같은 유래 — ASE TIMESTAMP 는 varbinary(8) 행 version 이지 시각이 아니다
                    Map.entry("TIMESTAMP", ColumnType.BINARY))),

            // ── SAP_IQ ─ 드라이버 미확보. 벤더 문서 기반, 미검증 ─────────────────────────────
            //    ASE 표를 공유하지 않는다 — 같은 철자의 뜻이 갈린다(TINYINT·TIMESTAMP).
            Map.entry(DbType.SAP_IQ, Map.ofEntries(
                    // ★ IQ 의 TINYINT 는 부호 없는 0~255 다
                    Map.entry("TINYINT", ColumnType.UTINYINT),
                    Map.entry("SMALLINT", ColumnType.SMALLINT),
                    Map.entry("INT", ColumnType.INTEGER),
                    Map.entry("INTEGER", ColumnType.INTEGER),
                    Map.entry("BIGINT", ColumnType.BIGINT),
                    Map.entry("UNSIGNED SMALLINT", ColumnType.USMALLINT),
                    Map.entry("UNSIGNED INT", ColumnType.UINTEGER),
                    Map.entry("UNSIGNED INTEGER", ColumnType.UINTEGER),
                    Map.entry("UNSIGNED BIGINT", ColumnType.UBIGINT),
                    Map.entry("DECIMAL", ColumnType.DECIMAL),
                    Map.entry("NUMERIC", ColumnType.DECIMAL),
                    Map.entry("MONEY", ColumnType.DECIMAL),
                    Map.entry("SMALLMONEY", ColumnType.DECIMAL),
                    Map.entry("FLOAT", ColumnType.DOUBLE),            // 정밀도 없는 FLOAT 는 8바이트
                    Map.entry("DOUBLE", ColumnType.DOUBLE),
                    Map.entry("DOUBLE PRECISION", ColumnType.DOUBLE),
                    Map.entry("REAL", ColumnType.REAL),
                    Map.entry("BIT", ColumnType.BOOLEAN),
                    Map.entry("DATE", ColumnType.DATE),
                    Map.entry("TIME", ColumnType.TIME),
                    Map.entry("DATETIME", ColumnType.TIMESTAMP),
                    Map.entry("SMALLDATETIME", ColumnType.TIMESTAMP),
                    // ★ ASE 와 반대 — IQ 의 TIMESTAMP 는 행 version 이 아니라 시각이다
                    Map.entry("TIMESTAMP", ColumnType.TIMESTAMP),
                    Map.entry("TIMESTAMP WITH TIME ZONE", ColumnType.TIMESTAMP_TZ),
                    Map.entry("CHAR", ColumnType.CHAR),
                    Map.entry("NCHAR", ColumnType.CHAR),
                    Map.entry("VARCHAR", ColumnType.VARCHAR),
                    Map.entry("NVARCHAR", ColumnType.VARCHAR),
                    Map.entry("SYSNAME", ColumnType.VARCHAR),
                    Map.entry("LONG VARCHAR", ColumnType.CLOB),
                    Map.entry("LONG NVARCHAR", ColumnType.CLOB),
                    Map.entry("TEXT", ColumnType.CLOB),
                    Map.entry("UNIQUEIDENTIFIERSTR", ColumnType.VARCHAR),
                    Map.entry("UNIQUEIDENTIFIER", ColumnType.UUID),
                    Map.entry("BINARY", ColumnType.BINARY),
                    Map.entry("VARBINARY", ColumnType.BINARY),
                    Map.entry("LONG BINARY", ColumnType.BLOB),
                    Map.entry("IMAGE", ColumnType.BLOB))),

            // ── SNOWFLAKE ─ 드라이버는 번들됨, 표는 아직 벤더 문서 기반·미검증 ─────────────────
            Map.entry(DbType.SNOWFLAKE, Map.ofEntries(
                    // Snowflake 의 정수형은 전부 NUMBER(38,0) 의 별칭이다
                    Map.entry("NUMBER", ColumnType.DECIMAL),
                    Map.entry("NUMERIC", ColumnType.DECIMAL),
                    Map.entry("INT", ColumnType.DECIMAL),
                    Map.entry("INTEGER", ColumnType.DECIMAL),
                    Map.entry("BIGINT", ColumnType.DECIMAL),
                    Map.entry("SMALLINT", ColumnType.DECIMAL),
                    Map.entry("TINYINT", ColumnType.DECIMAL),
                    Map.entry("BYTEINT", ColumnType.DECIMAL),
                    // ★ 부동소수는 전부 64-bit — REAL/FLOAT4 도 64-bit다(이름과 다르다)
                    Map.entry("FLOAT", ColumnType.DOUBLE),
                    Map.entry("FLOAT4", ColumnType.DOUBLE),
                    Map.entry("FLOAT8", ColumnType.DOUBLE),
                    Map.entry("REAL", ColumnType.DOUBLE),
                    Map.entry("DOUBLE PRECISION", ColumnType.DOUBLE),
                    Map.entry("STRING", ColumnType.VARCHAR),
                    Map.entry("TEXT", ColumnType.VARCHAR),
                    Map.entry("CHARACTER", ColumnType.CHAR),
                    Map.entry("VARBINARY", ColumnType.BINARY),
                    Map.entry("DATETIME", ColumnType.TIMESTAMP),
                    Map.entry("TIMESTAMP_NTZ", ColumnType.TIMESTAMP),
                    Map.entry("TIMESTAMP_LTZ", ColumnType.TIMESTAMP_TZ),
                    Map.entry("TIMESTAMP_TZ", ColumnType.TIMESTAMP_TZ),
                    Map.entry("VARIANT", ColumnType.OTHER),
                    Map.entry("OBJECT", ColumnType.STRUCT),
                    Map.entry("ARRAY", ColumnType.LIST),
                    Map.entry("GEOGRAPHY", ColumnType.OTHER),
                    Map.entry("GEOMETRY", ColumnType.OTHER))),

            // ── DATABRICKS ─ 드라이버 미확보. Spark SQL 문서 기반, 미검증 ───────────────────
            Map.entry(DbType.DATABRICKS, Map.ofEntries(
                    Map.entry("BYTE", ColumnType.TINYINT),
                    Map.entry("SHORT", ColumnType.SMALLINT),
                    Map.entry("INT", ColumnType.INTEGER),
                    Map.entry("LONG", ColumnType.BIGINT),
                    Map.entry("FLOAT", ColumnType.REAL),              // Spark FLOAT 는 32-bit
                    Map.entry("DEC", ColumnType.DECIMAL),
                    Map.entry("NUMERIC", ColumnType.DECIMAL),
                    Map.entry("STRING", ColumnType.VARCHAR),
                    // ★ Spark TIMESTAMP 는 instant(TZ 인식). TIMESTAMP_NTZ 가 TZ 없는 쪽이다.
                    Map.entry("TIMESTAMP", ColumnType.TIMESTAMP_TZ),
                    Map.entry("TIMESTAMP_NTZ", ColumnType.TIMESTAMP),
                    Map.entry("ARRAY", ColumnType.LIST),
                    Map.entry("MAP", ColumnType.MAP),
                    Map.entry("STRUCT", ColumnType.STRUCT),
                    Map.entry("VARIANT", ColumnType.OTHER))));

    /** Redshift 가 이 표를 재사용한다 — 여기 넣는 항목은 양쪽에 걸린다. */
    private static Map<String, ColumnType> postgresTypes() {
        return Map.ofEntries(
                Map.entry("INT2", ColumnType.SMALLINT),      // Types.SMALLINT(5)
                Map.entry("INT4", ColumnType.INTEGER),       // Types.INTEGER(4)
                Map.entry("INT8", ColumnType.BIGINT),        // Types.BIGINT(-5)
                Map.entry("OID", ColumnType.BIGINT),         // Types.BIGINT(-5)
                Map.entry("SERIAL", ColumnType.INTEGER),     // = int4 (DDL 전용 별칭)
                Map.entry("BIGSERIAL", ColumnType.BIGINT),   // = int8
                Map.entry("SMALLSERIAL", ColumnType.SMALLINT),
                Map.entry("MONEY", ColumnType.DOUBLE),       // Types.DOUBLE(8) — 드라이버 판단
                Map.entry("NUMERIC", ColumnType.DECIMAL),    // Types.NUMERIC(2)
                Map.entry("FLOAT4", ColumnType.REAL),        // Types.REAL(7)
                Map.entry("FLOAT8", ColumnType.DOUBLE),      // Types.DOUBLE(8)
                Map.entry("BPCHAR", ColumnType.CHAR),        // Types.CHAR(1) — blank-padded char
                Map.entry("TEXT", ColumnType.VARCHAR),       // Types.VARCHAR(12)
                Map.entry("NAME", ColumnType.VARCHAR),       // Types.VARCHAR(12)
                Map.entry("VARBIT", ColumnType.OTHER),       // Types.OTHER(1111)
                Map.entry("BYTEA", ColumnType.BINARY),       // Types.BINARY(-2)
                Map.entry("BOOL", ColumnType.BOOLEAN),       // Types.BIT(-7) → fromJdbc = BOOLEAN
                Map.entry("BIT", ColumnType.BOOLEAN),        // Types.BIT(-7)
                // ⚠️ 드라이버는 timetz/timestamptz 를 TZ 없는 TIME/TIMESTAMP 로 보고한다.
                //    JDBC 직결 경로도 그렇게 읽으므로 두 경로를 맞추기 위해 그대로 따른다.
                Map.entry("TIMETZ", ColumnType.TIME),        // Types.TIME(92)
                Map.entry("TIMESTAMPTZ", ColumnType.TIMESTAMP),  // Types.TIMESTAMP(93)
                Map.entry("REFCURSOR", ColumnType.OTHER),    // Types.REF_CURSOR(2012)
                Map.entry("JSON", ColumnType.OTHER),         // Types.OTHER(1111)
                Map.entry("JSONB", ColumnType.OTHER),        // Types.OTHER(1111)
                Map.entry("UUID", ColumnType.UUID),          // 드라이버는 OTHER, 캐리어엔 UUID 가 있다
                Map.entry("POINT", ColumnType.OTHER),        // Types.OTHER(1111)
                Map.entry("BOX", ColumnType.OTHER));         // Types.OTHER(1111)
    }

    private static Map<String, ColumnType> bigQueryTypes() {
        Map<String, ColumnType> m = new HashMap<>();
        for (StandardSQLTypeName type : StandardSQLTypeName.values()) {
            m.put(type.name(), BigQueryService.columnTypeOf(type.name()));
        }
        for (LegacySQLTypeName type : LegacySQLTypeName.values()) {
            m.put(type.name(), BigQueryService.columnTypeOf(type.name()));
        }
        return Map.copyOf(m);
    }

    private static Map<String, ColumnType> redshiftTypes() {
        Map<String, ColumnType> m = new HashMap<>(postgresTypes());
        m.put("SUPER", ColumnType.OTHER);        // 반정형 — 조인 키가 될 수 없다
        m.put("VARBYTE", ColumnType.BINARY);
        m.put("HLLSKETCH", ColumnType.OTHER);
        m.put("GEOMETRY", ColumnType.OTHER);
        m.put("GEOGRAPHY", ColumnType.OTHER);
        return Map.copyOf(m);
    }

    /** ORACLE 표 — Tibero 가 그대로 쓴다(타입 체계가 Oracle 호환이고 전용 방언도 두지 않았다). */
    private static Map<String, ColumnType> oracleTypes() {
        return Map.ofEntries(
                    Map.entry("VARCHAR2", ColumnType.VARCHAR),        // Types.VARCHAR(12)
                    Map.entry("NVARCHAR", ColumnType.VARCHAR),        // Types.NVARCHAR(-9)
                    Map.entry("NVARCHAR2", ColumnType.VARCHAR),       // = NVARCHAR (SQL 상의 철자)
                    Map.entry("NCHAR", ColumnType.CHAR),              // Types.NCHAR(-15)
                    Map.entry("NUMBER", ColumnType.DECIMAL),          // Types.NUMERIC(2)
                    Map.entry("FLOAT", ColumnType.DOUBLE),            // Types.FLOAT(6) — Oracle FLOAT 는 64-bit
                    Map.entry("LONG", ColumnType.VARCHAR),            // Types.LONGVARCHAR(-1)
                    Map.entry("RAW", ColumnType.BINARY),              // Types.BINARY(-2)
                    Map.entry("LONG RAW", ColumnType.BINARY),         // Types.LONGVARBINARY(-4)
                    Map.entry("CLOB", ColumnType.CLOB),               // Types.CLOB(2005)
                    Map.entry("NCLOB", ColumnType.CLOB),              // Types.NCLOB(2011)
                    Map.entry("BLOB", ColumnType.BLOB),               // Types.BLOB(2004)
                    Map.entry("ROWID", ColumnType.OTHER),             // Types.ROWID(-8) → fromJdbc = OTHER
                    Map.entry("XMLTYPE", ColumnType.OTHER),           // Types.SQLXML(2009) → fromJdbc = OTHER
                    Map.entry("OBJECT", ColumnType.STRUCT),           // Types.STRUCT(2002)
                    Map.entry("VARRAY", ColumnType.LIST),             // Types.ARRAY(2003)
                    Map.entry("NESTED_TABLE", ColumnType.LIST),       // Types.ARRAY(2003)
                    Map.entry("REF", ColumnType.OTHER),               // Types.REF(2006) → fromJdbc = OTHER
                    Map.entry("DATE", ColumnType.TIMESTAMP),          // ★ 승격 — VENDOR_PRIORITY_TOKENS 참조
                    // 아래는 드라이버가 Oracle 고유 코드를 쓰는 항목 — 사람이 판정
                    Map.entry("BINARY_FLOAT", ColumnType.REAL),       // 32-bit IEEE754
                    Map.entry("BINARY FLOAT", ColumnType.REAL),       // OracleType enum 철자
                    Map.entry("BINARY_DOUBLE", ColumnType.DOUBLE),    // 64-bit IEEE754
                    Map.entry("BINARY DOUBLE", ColumnType.DOUBLE),
                    Map.entry("TIMESTAMP WITH TIME ZONE", ColumnType.TIMESTAMP_TZ),
                    // LOCAL TIME ZONE 은 session TZ 로 정규화되어 도착 → offset 없는 TIMESTAMP
                    Map.entry("TIMESTAMP WITH LOCAL TIME ZONE", ColumnType.TIMESTAMP),
                    Map.entry("INTERVAL YEAR TO MONTH", ColumnType.INTERVAL),
                    Map.entry("INTERVAL DAY TO SECOND", ColumnType.INTERVAL),
                    Map.entry("UROWID", ColumnType.OTHER),
                    Map.entry("BFILE", ColumnType.BLOB),              // 외부 바이너리 로케이터
                    Map.entry("JSON", ColumnType.JSON),               // Oracle 21c 네이티브 JSON
                    Map.entry("PLSQL_BOOLEAN", ColumnType.BOOLEAN));
    }

    /** {@code UNSIGNED} 변형은 등재하지 않는다 — {@link #normalizeToken} 이 접미를 떼어낸다. */
    private static Map<String, ColumnType> mysqlTypes() {
        return Map.ofEntries(
                Map.entry("INT", ColumnType.INTEGER),          // Types.INTEGER(4)
                Map.entry("MEDIUMINT", ColumnType.INTEGER),    // Types.INTEGER(4)
                Map.entry("YEAR", ColumnType.DATE),            // Types.DATE(91)
                Map.entry("DATETIME", ColumnType.TIMESTAMP),   // Types.TIMESTAMP(93)
                Map.entry("BIT", ColumnType.BOOLEAN),          // Types.BIT(-7)
                Map.entry("JSON", ColumnType.VARCHAR),         // Types.LONGVARCHAR(-1) — 드라이버 판단
                Map.entry("ENUM", ColumnType.CHAR),            // Types.CHAR(1)
                Map.entry("SET", ColumnType.CHAR),             // Types.CHAR(1)
                Map.entry("TINYTEXT", ColumnType.VARCHAR),     // Types.VARCHAR(12)
                Map.entry("TEXT", ColumnType.VARCHAR),         // Types.LONGVARCHAR(-1)
                Map.entry("MEDIUMTEXT", ColumnType.VARCHAR),   // Types.LONGVARCHAR(-1)
                Map.entry("LONGTEXT", ColumnType.VARCHAR),     // Types.LONGVARCHAR(-1)
                Map.entry("VARBINARY", ColumnType.BINARY),     // Types.VARBINARY(-3)
                Map.entry("TINYBLOB", ColumnType.BINARY),      // Types.VARBINARY(-3)
                // ★ 드라이버는 BLOB 계열 전부를 LONGVARBINARY 로 보고한다 → 캐리어 BLOB 이 아니라 BINARY
                Map.entry("BLOB", ColumnType.BINARY),          // Types.LONGVARBINARY(-4)
                Map.entry("MEDIUMBLOB", ColumnType.BINARY),    // Types.LONGVARBINARY(-4)
                Map.entry("LONGBLOB", ColumnType.BINARY),      // Types.LONGVARBINARY(-4)
                Map.entry("GEOMETRY", ColumnType.BINARY),      // Types.BINARY(-2)
                Map.entry("VECTOR", ColumnType.BINARY),        // Types.LONGVARBINARY(-4)
                // ★ MySQL FLOAT 는 32-bit — JDBC 의 FLOAT(64-bit)와 이름이 같고 뜻이 다르다
                Map.entry("FLOAT", ColumnType.REAL));          // Types.REAL(7)
    }

    /**
     * {@link Types} 상수 <b>이름</b> → 그 상수의 값. {@code "TIMESTAMP_WITH_TIMEZONE"} → {@code 2014}.
     *
     * <p><b>손으로 옮겨적지 않는다 — {@link Types} 자신에게 리플렉션으로 묻는다.</b> 이름을 코드로 바꾼 뒤
     * 해석은 숫자 경로와 <b>동일한 {@link ColumnType#fromJdbc} 한 함수</b>로 수렴시킨다. 그래서
     * {@code "NUMERIC"} 과 {@code 2} 는 정의상 같은 답을 낸다.
     */
    private static final Map<String, Integer> JDBC_TYPE_NAMES = scanJdbcTypeNames();

    private static Map<String, Integer> scanJdbcTypeNames() {
        Map<String, Integer> names = new HashMap<>();
        for (Field f : Types.class.getFields()) {
            if (f.getType() == int.class && Modifier.isStatic(f.getModifiers())) {
                try {
                    names.put(f.getName().toUpperCase(Locale.ROOT), f.getInt(null));
                } catch (IllegalAccessException e) {
                    // public static final int — 도달 불가
                }
            }
        }
        return Map.copyOf(names);
    }

    static ColumnType resolve(DbType db, Object rawType) {
        return resolve(db, rawType, TypeVocabulary.AUTO);
    }

    /**
     * wire 의 {@code type} 값 → {@link ColumnType}.
     *
     * <p><b>어휘 선언({@code vocab})이 판정 순서를 정한다:</b>
     * <ul>
     *   <li>{@code NATIVE} — 벤더 표가 캐리어 토큰을 <b>이긴다</b>. MSSQL {@code TIMESTAMP} 가
     *       {@code BINARY} 로 읽히는 경로가 여기뿐이다.</li>
     *   <li>{@code CARRIER} — 벤더 표를 <b>보지 않는다</b>. 선언을 신뢰한다. Oracle {@code DATE} 승격도
     *       하지 않는다(계약을 지킨 gateway 가 보낸 {@code DATE} 는 날짜-only 라는 뜻이므로).</li>
     *   <li>{@code AUTO} — 캐리어 우선의 관용 해석. 벤더 표는 캐리어·JDBC 가 모두 실패한
     *       뒤에만 본다. 예외는 {@link #VENDOR_PRIORITY_TOKENS} 뿐.</li>
     * </ul>
     *
     * <p>어느 어휘든 <b>숫자 코드가 최우선</b>이다 — 숫자는 모호할 수 없고, 벤더 보정을 받지 않는다.
     * {@code Types.DATE}(91)는 Oracle DbSource 이라도 {@code DATE} 다(문자열 {@code "DATE"} 와 다른 신호).
     *
     * <p><b>AUTO 에서 JDBC 이름이 벤더 표보다 먼저인 이유 — 정밀도는 넓히는 쪽이 안전하다.</b>
     * MySQL {@code "FLOAT"} 가 선언 없이 오면 JDBC {@code FLOAT}(64-bit) → {@code DOUBLE} 로 읽는다.
     * MySQL 원문이었다면 실제는 32-bit 라 <b>넓게</b> 기록한 셈인데, 값은 그대로 들어가므로 손실이 없다.
     * 반대로 벤더 표를 먼저 봐서 {@code REAL}(32-bit)로 기록했는데 실제가 64-bit 였다면 federation 적재가
     * 32-bit 로 접혀 <b>정밀도가 소실</b>된다. 모호할 때는 넓은 쪽이 안전하다. {@code NATIVE} 선언이 있으면
     * 정확히 {@code REAL} 로 읽는다.
     *
     * @param db      DbSource 의 dialect. null 이면 벤더 단계를 건너뛴다.
     * @param rawType wire 값 그대로 — {@link Number} 만 {@link Types} 코드로 읽는다. 문자열은 숫자만 들었어도 토큰이다
     * @param vocab   gateway 가 선언한 어휘. null 이면 {@link TypeVocabulary#AUTO}
     * @return 해석된 타입, 해석 불가면 {@code null} (호출자가 warn 후 {@link ColumnType#OTHER})
     */
    static ColumnType resolve(DbType db, Object rawType, TypeVocabulary vocab) {
        // 0단 — java.sql.Types 숫자 코드. 어휘와 무관하게 최우선이고 벤더 보정을 받지 않는다.
        if (rawType instanceof Number code) {
            return fromJdbcCode(code);
        }
        if (rawType == null || String.valueOf(rawType).isBlank()) {
            return null;
        }
        TypeVocabulary v = vocab == null ? TypeVocabulary.AUTO : vocab;
        String token = normalizeToken(String.valueOf(rawType).trim());

        // NATIVE 선언 — 벤더 표가 캐리어를 이긴다.
        if (v == TypeVocabulary.NATIVE) {
            ColumnType vendor = vendorLookup(db, token);
            if (vendor != null) {
                return vendor;
            }
            return carrierOrJdbc(token);
        }

        // AUTO — 충돌 불가능한 벤더 토큰만 캐리어보다 먼저.
        if (v == TypeVocabulary.AUTO && db != null) {
            ColumnType priority = VENDOR_PRIORITY_TOKENS.getOrDefault(db, Map.of()).get(token);
            if (priority != null) {
                return priority;
            }
        }

        ColumnType standard = carrierOrJdbc(token);
        if (standard != null) {
            return standard;
        }

        // AUTO 에서만 벤더 표로 흘러간다. CARRIER/JDBC 선언은 여기 오지 않는다.
        return v == TypeVocabulary.AUTO ? vendorLookup(db, token) : null;
    }

    /** 정수가 아니거나 int 범위 밖이면 {@code null} — {@link Types} 코드가 아니다. */
    private static ColumnType fromJdbcCode(Number code) {
        try {
            return ColumnType.fromJdbc(new BigDecimal(code.toString()).intValueExact());
        } catch (ArithmeticException | NumberFormatException e) {
            return null;
        }
    }

    /** 캐리어 토큰 → {@link Types} 상수 이름 순. 벤더 지식 0. */
    private static ColumnType carrierOrJdbc(String token) {
        ColumnType carrier = WIRE_TYPES.get(token);
        if (carrier != null) {
            return carrier;
        }
        Integer jdbcCode = JDBC_TYPE_NAMES.get(token);
        return jdbcCode != null ? ColumnType.fromJdbc(jdbcCode) : null;
    }

    private static ColumnType vendorLookup(DbType db, String token) {
        if (db == null) {
            return null;
        }
        return VENDOR_TYPES.getOrDefault(db, Map.of()).get(token);
    }

    /**
     * 토큰 정규화 — 파라미터 구간 제거 + 공백 축약 + 대문자.
     * {@code NUMBER(10,2)}→{@code NUMBER}, {@code TIMESTAMP(6) WITH TIME ZONE}→
     * {@code TIMESTAMP WITH TIME ZONE}, {@code VARCHAR2(50 BYTE)}→{@code VARCHAR2}.
     *
     * <p><b>이것은 파라미터 분해이지 부분 문자열 매칭이 아니다</b> — prior-art 가 금지하는 것은
     * {@code contains("INT")} 류의 포함 판정({@code POINT} 오분류)이다. 여기서는 괄호 안 파라미터를
     * 떼어낸 뒤 남은 이름을 <b>정확 토큰</b>으로 표 조회한다. 표에 없으면 매칭되지 않는다.
     *
     * <p>{@code UNSIGNED} 접미도 떼어낸다 — MySQL 드라이버가 {@code INT UNSIGNED} 와 {@code INT} 를
     * 같은 {@code Types.INTEGER} 로 보고하므로(부호는 캐리어 어휘가 표현하지 않는다) 표를 두 배로
     * 늘리는 대신 여기서 정규화한다.
     */
    private static String normalizeToken(String raw) {
        String stripped = TYPE_PARAMS.matcher(raw).replaceAll(" ");
        String token = WHITESPACE.matcher(stripped).replaceAll(" ").trim().toUpperCase(Locale.ROOT);
        if (token.endsWith(" UNSIGNED")) {
            token = token.substring(0, token.length() - " UNSIGNED".length()).trim();
        }
        return token;
    }

    /**
     * 시각 문자열 값의 형식 정규화 — ISO(`2026-06-16T09:00:00`) 와 공백 구분자
     * (`2026-06-16 09:00:00.0`, JDBC {@code Timestamp.toString()} 형태) 둘 다 받는다.
     *
     * <p>{@link DbType} 을 받지 않는다 — <b>깨진 것은 형식이지 벤더가 아니다</b>. 어느 gateway 가 보내든
     * 같은 두 형식이며, 벤더 분기를 값 경로에 들이면 벤더 지식이 캐리어까지 샌다.
     */
    static String normalizeTemporal(String raw, ColumnType type) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.length() > 10 && s.charAt(10) == ' ') {
            s = s.substring(0, 10) + 'T' + s.substring(11);
        }
        if (s.length() == 10 && (type == ColumnType.TIMESTAMP || type == ColumnType.TIMESTAMP_TZ)) {
            s = s + "T00:00:00";
        }
        return s;
    }
}
