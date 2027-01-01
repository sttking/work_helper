package com.daquv.quvi.dto.query;

import java.sql.Types;
import java.util.Locale;
import java.util.Map;

/**
 * SQL 결과 캐리어 헤더의 <b>소스 타입</b> — 소스(result-set metadata)가 말한 타입의 충실한 기록.
 *
 * <p><b>세 가지 "타입"을 혼동하지 말 것:</b>
 * <ul>
 *   <li>{@code ColumnType} (이 enum) — <b>소스 타입</b>. {@link ColumnHeader} 가 실어 나른다. 무손실.</li>
 *   <li>{@code ColumnMetadata.type} — <b>표시 타입</b>. LLM/SL/캐시가 채우는 닫힌 어휘(응답 조립 산물).</li>
 *   <li>{@code TypeConformanceMapper.fromCarrier} 산출 문자열 — <b>DuckDB 적재 타입</b>.
 *       이 enum 에서 <b>파생</b>되며 의도적으로 손실적이다(nested → VARCHAR 등).</li>
 * </ul>
 *
 * <p>어휘가 DuckDB 토큰까지 덮는 이유: DuckDB 에서 읽은 slice 는 타입원이 DuckDB 자신이라
 * {@code HUGEINT}/{@code UBIGINT}/{@code LIST} 같은 토큰이 실제로 도착한다. 이들이 {@link #OTHER}
 * 나 {@link #VARCHAR} 로 뭉개지면 join key 가 문자열이 되어 비교 의미가 깨진다
 * (사전순 {@code '10' < '9'}).
 *
 * <p><b>금지 패턴</b>(prior-art 가 범한 실수): 부분 문자열 매칭({@code contains("INT")} → {@code POINT} 오분류).
 * 판정은 <b>정확 토큰</b>으로만 한다 — {@code DECIMAL(38,9)} 같은 파라미터화 타입은 토큰({@code DECIMAL})과
 * {@code precision}/{@code scale} 로 <b>분해되어</b> 도착해야 하며, 여기서 문자열을 파싱하지 않는다.
 */
public enum ColumnType {
    BOOLEAN,

    // signed integer
    TINYINT,
    SMALLINT,
    INTEGER,
    BIGINT,
    HUGEINT,

    // unsigned integer (DuckDB — 조립 결과에서 실제로 도착한다)
    UTINYINT,
    USMALLINT,
    UINTEGER,
    UBIGINT,
    UHUGEINT,

    /** 고정 소수점. {@code precision}/{@code scale} 과 함께여야 의미가 완성된다. */
    DECIMAL,
    /** 32-bit 부동소수 (DuckDB {@code FLOAT}/{@code REAL}, JDBC {@code Types.REAL}). */
    REAL,
    /** 64-bit 부동소수 (DuckDB {@code DOUBLE}, JDBC {@code Types.FLOAT}/{@code Types.DOUBLE}). */
    DOUBLE,

    CHAR,
    VARCHAR,
    CLOB,

    BINARY,
    BLOB,

    DATE,
    TIME,
    TIME_TZ,
    TIMESTAMP,
    TIMESTAMP_TZ,
    INTERVAL,

    UUID,
    JSON,

    // nested/특수 — 조인 키가 될 수 없다.
    LIST,
    STRUCT,
    MAP,

    /** 소스가 말한 타입을 이 어휘로 표현할 수 없다. 적재 시 VARCHAR 로 접힌다. */
    OTHER;

    /**
     * DuckDB 타입 토큰 → {@code ColumnType}. <b>정확 토큰 매칭만</b> — 파라미터({@code (38,9)})가 붙은
     * 문자열을 넘기면 안 된다(호출자가 토큰/precision/scale 로 분해해서 넘긴다).
     *
     * <p>⚠️ DuckDB 의 {@code FLOAT} 는 <b>32-bit</b>(= {@code REAL})다. 이름만 보고 {@link #DOUBLE} 로
     * 매핑하면 64→32 가 아니라 32→64 로 <b>거짓 확대</b>된다. DuckDB {@code DOUBLE} 만 64-bit.
     */
    public static ColumnType fromDuckDbToken(String token) {
        if (token == null || token.isBlank()) {
            return OTHER;
        }
        ColumnType mapped = DUCKDB_TOKENS.get(token.trim().toUpperCase(Locale.ROOT));
        return mapped != null ? mapped : OTHER;
    }

    /**
     * DuckDB 어휘표 자체(불변). {@link #fromDuckDbToken} 이 미등재 토큰을 {@link #OTHER} 로 접어버리는
     * 것과 달리, <b>"표에 없음"을 null 로 구분해야 하는</b> 소비처를 위한 것이다 — 다른 어휘와 경합시킬
     * 때 "이 표는 이 토큰을 모른다"와 "이 표가 OTHER 라고 말했다"는 다른 신호다.
     */
    public static Map<String, ColumnType> duckDbTokens() {
        return DUCKDB_TOKENS;
    }

    /** {@link java.sql.Types} 코드 → {@code ColumnType}. precision/scale 은 호출자가 metadata 에서 따로 싣는다. */
    public static ColumnType fromJdbc(int sqlType) {
        switch (sqlType) {
            case Types.BIT:
            case Types.BOOLEAN:
                return BOOLEAN;

            case Types.TINYINT:
                return TINYINT;
            case Types.SMALLINT:
                return SMALLINT;
            case Types.INTEGER:
                return INTEGER;
            case Types.BIGINT:
                return BIGINT;

            // ⚠️ JDBC 의 FLOAT 는 64-bit (SQL 표준). 32-bit 는 REAL 이다 — DuckDB 와 이름이 반대다.
            case Types.REAL:
                return REAL;
            case Types.FLOAT:
            case Types.DOUBLE:
                return DOUBLE;

            case Types.DECIMAL:
            case Types.NUMERIC:
                return DECIMAL;

            case Types.DATE:
                return DATE;
            case Types.TIME:
                return TIME;
            case Types.TIME_WITH_TIMEZONE:
                return TIME_TZ;
            case Types.TIMESTAMP:
                return TIMESTAMP;
            case Types.TIMESTAMP_WITH_TIMEZONE:
                return TIMESTAMP_TZ;

            case Types.BINARY:
            case Types.VARBINARY:
            case Types.LONGVARBINARY:
                return BINARY;
            case Types.BLOB:
                return BLOB;

            case Types.CHAR:
            case Types.NCHAR:
                return CHAR;
            case Types.CLOB:
            case Types.NCLOB:
                return CLOB;
            case Types.VARCHAR:
            case Types.LONGVARCHAR:
            case Types.NVARCHAR:
            case Types.LONGNVARCHAR:
                return VARCHAR;

            case Types.ARRAY:
                return LIST;
            case Types.STRUCT:
                return STRUCT;

            case Types.OTHER:
            default:
                // 미지 타입 — 적재 시 VARCHAR 로 접힌다.
                return OTHER;
        }
    }

    /**
     * {@link #fromJdbc(int)} 에 vendor 타입 이름을 더한다 — 드라이버가 표준 코드로 보고하지 않는 타입을 이름으로
     * 가른다. 시간대를 드는 시각(PostgreSQL {@code timestamptz}·Oracle TZ/LTZ 는 {@code Types.TIMESTAMP},
     * PostgreSQL {@code timetz} 는 {@code Types.TIME}, MSSQL {@code DATETIMEOFFSET} 은 vendor 코드라 {@code OTHER}),
     * Oracle {@code BINARY_FLOAT}/{@code BINARY_DOUBLE}(vendor 코드 100/101)·{@code INTERVALYM}/{@code INTERVALDS}
     * (vendor 코드 -103/-104), PostgreSQL {@code interval}/{@code uuid}/{@code json}/{@code jsonb}({@code OTHER}), 같은
     * 폭의 부호 있는 코드로 보고되는 MySQL·MariaDB 의 {@code ... UNSIGNED} 정수가 그렇다.
     * 이름은 <b>정확 토큰</b>으로만 본다. 시간대 없는 같은 시각, 부호 있는 정수, 미지로 보고된 컬럼만 올리고, 다른
     * 타입은 건드리지 않는다.
     */
    public static ColumnType fromJdbc(int sqlType, String typeName) {
        ColumnType type = fromJdbc(sqlType);
        ColumnType named = typeName != null ? VENDOR_TYPE_NAMES.get(normalizeTypeName(typeName)) : null;
        if (named == null) {
            return type;
        }
        boolean liftable = type == OTHER
                || (type == TIMESTAMP && named == TIMESTAMP_TZ)
                || (type == TIME && named == TIME_TZ)
                || (type.isInteger() && named.isInteger());
        return liftable ? named : type;
    }

    /**
     * {@code unsigned} 는 result-set metadata 가 이 컬럼을 부호 없다고 보고했다는 뜻이다 — 정수면 같은 폭의 부호
     * 없는 타입이 된다(부호 있는 같은 폭은 윗 절반 값에서 적재가 넘친다). 그 보고를 믿을지는 호출자가 정한다.
     */
    public static ColumnType fromJdbc(int sqlType, String typeName, boolean unsigned) {
        ColumnType type = fromJdbc(sqlType, typeName);
        if (!unsigned) {
            return type;
        }
        switch (type) {
            case TINYINT: return UTINYINT;
            case SMALLINT: return USMALLINT;
            case INTEGER: return UINTEGER;
            case BIGINT: return UBIGINT;
            case HUGEINT: return UHUGEINT;
            default: return type;
        }
    }

    /**
     * DuckDB 소스용 {@link #fromJdbc(int, String)} — 정수와 부동소수는 DuckDB 가 보고한 타입 이름으로 읽는다.
     * duckdb_jdbc 1.0.0 은 {@code HUGEINT}·부호 없는 정수를 {@code Types.JAVA_OBJECT} 로(→ {@link #OTHER} → VARCHAR 적재,
     * {@code '10' < '9'}), 32-bit {@code FLOAT} 를 JDBC 에선 64-bit 인 {@code Types.FLOAT} 로 보고한다.
     * 함정: 이름 {@code FLOAT} 를 32-bit 로 읽는 것은 DuckDB 에서만 맞다(MSSQL·Snowflake 의 {@code FLOAT} 는 64-bit) —
     * vendor 이름 표에 넣지 말 것.
     */
    public static ColumnType fromDuckDbJdbc(int sqlType, String typeName) {
        ColumnType type = fromJdbc(sqlType, typeName);
        ColumnType named = typeName != null ? DUCKDB_TOKENS.get(normalizeTypeName(typeName)) : null;
        return named != null && (named.isInteger() || named == REAL || named == DOUBLE) ? named : type;
    }

    /** {@code TIMESTAMP(6) WITH TIME ZONE} → {@code TIMESTAMP WITH TIME ZONE}: 정밀도 괄호와 공백 차이를 접는다. */
    private static String normalizeTypeName(String typeName) {
        return typeName.replaceAll("\\([^)]*\\)", "").trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    private static final Map<String, ColumnType> VENDOR_TYPE_NAMES = Map.ofEntries(
            Map.entry("TIMESTAMPTZ", TIMESTAMP_TZ), Map.entry("TIMESTAMP WITH TIME ZONE", TIMESTAMP_TZ),
            Map.entry("TIMESTAMP WITH LOCAL TIME ZONE", TIMESTAMP_TZ), Map.entry("DATETIMEOFFSET", TIMESTAMP_TZ),
            Map.entry("TIMESTAMP_TZ", TIMESTAMP_TZ), Map.entry("TIMESTAMP_LTZ", TIMESTAMP_TZ),
            Map.entry("TIMETZ", TIME_TZ), Map.entry("TIME WITH TIME ZONE", TIME_TZ),
            Map.entry("BINARY_FLOAT", REAL), Map.entry("BINARY_DOUBLE", DOUBLE),
            // Oracle 의 값 표기("+01-02")는 DuckDB 가 읽지 못한다 — 적재 sink 가 읽는 표기로 바꿔 싣는다.
            Map.entry("INTERVAL", INTERVAL), Map.entry("INTERVALYM", INTERVAL), Map.entry("INTERVALDS", INTERVAL),
            Map.entry("INTERVAL YEAR TO MONTH", INTERVAL), Map.entry("INTERVAL DAY TO SECOND", INTERVAL),
            Map.entry("UUID", UUID), Map.entry("JSON", JSON), Map.entry("JSONB", JSON),
            // MySQL·MariaDB: 부호 없는 정수를 같은 폭의 부호 있는 코드(INT UNSIGNED → Types.INTEGER)로 보고한다.
            Map.entry("TINYINT UNSIGNED", UTINYINT), Map.entry("SMALLINT UNSIGNED", USMALLINT),
            Map.entry("MEDIUMINT UNSIGNED", UINTEGER), Map.entry("INT UNSIGNED", UINTEGER),
            Map.entry("INTEGER UNSIGNED", UINTEGER), Map.entry("BIGINT UNSIGNED", UBIGINT));

    /** 정수 계열(부호 유무 무관) — 조인 키 비교 의미 판정용. */
    public boolean isInteger() {
        switch (this) {
            case TINYINT: case SMALLINT: case INTEGER: case BIGINT: case HUGEINT:
            case UTINYINT: case USMALLINT: case UINTEGER: case UBIGINT: case UHUGEINT:
                return true;
            default:
                return false;
        }
    }

    /** 수치 계열 — {@code DECIMAL}/부동소수 포함. */
    public boolean isNumeric() {
        return isInteger() || this == DECIMAL || this == REAL || this == DOUBLE;
    }

    /**
     * 이 타입 칸에서 읽은 값을 소스 밖으로 옮길 때의 값 — {@link #CHAR} 문자열은 뒤 공백을 뗀 것, 그 밖은 그대로.
     *
     * <p>함정: CHAR(n) 의 뒤 공백은 값이 아니라 칸 채우기다 — 소스는 비교에서 무시하는데 다른 엔진·VARCHAR 열로 옮겨진
     * 공백은 값이 되어, 같은 코드끼리의 조인·조건이 에러 없이 0행이 된다. 앞 공백과 VARCHAR 의 뒤 공백은 값이라 그대로 둔다.
     */
    public Object carried(Object value) {
        if (this != CHAR || !(value instanceof String text)) {
            return value;
        }
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == ' ') {
            end--;
        }
        return text.substring(0, end);
    }

    /**
     * DuckDB 가 실제로 뱉는 타입 이름 → enum. DuckDB alias 를 정확 토큰으로 나열한다
     * (부분 문자열 매칭 금지 — 이 표에 없으면 {@link #OTHER}).
     */
    private static final Map<String, ColumnType> DUCKDB_TOKENS = Map.ofEntries(
            Map.entry("BOOLEAN", BOOLEAN), Map.entry("BOOL", BOOLEAN), Map.entry("LOGICAL", BOOLEAN),

            Map.entry("TINYINT", TINYINT), Map.entry("INT1", TINYINT),
            Map.entry("SMALLINT", SMALLINT), Map.entry("INT2", SMALLINT), Map.entry("SHORT", SMALLINT),
            Map.entry("INTEGER", INTEGER), Map.entry("INT", INTEGER), Map.entry("INT4", INTEGER),
            Map.entry("SIGNED", INTEGER),
            Map.entry("BIGINT", BIGINT), Map.entry("INT8", BIGINT), Map.entry("LONG", BIGINT),
            Map.entry("HUGEINT", HUGEINT), Map.entry("INT128", HUGEINT),

            Map.entry("UTINYINT", UTINYINT), Map.entry("UINT8", UTINYINT),
            Map.entry("USMALLINT", USMALLINT), Map.entry("UINT16", USMALLINT),
            Map.entry("UINTEGER", UINTEGER), Map.entry("UINT32", UINTEGER),
            Map.entry("UBIGINT", UBIGINT), Map.entry("UINT64", UBIGINT),
            Map.entry("UHUGEINT", UHUGEINT), Map.entry("UINT128", UHUGEINT),

            Map.entry("DECIMAL", DECIMAL), Map.entry("NUMERIC", DECIMAL),

            // DuckDB: FLOAT/REAL/FLOAT4 = 32-bit, DOUBLE/FLOAT8 = 64-bit (JDBC 와 이름이 반대).
            Map.entry("FLOAT", REAL), Map.entry("REAL", REAL), Map.entry("FLOAT4", REAL),
            Map.entry("DOUBLE", DOUBLE), Map.entry("FLOAT8", DOUBLE),

            Map.entry("VARCHAR", VARCHAR), Map.entry("TEXT", VARCHAR), Map.entry("STRING", VARCHAR),
            Map.entry("CHAR", CHAR), Map.entry("BPCHAR", CHAR),

            Map.entry("BLOB", BLOB), Map.entry("BYTEA", BLOB), Map.entry("BINARY", BINARY),
            Map.entry("VARBINARY", BINARY),

            Map.entry("DATE", DATE),
            Map.entry("TIME", TIME),
            Map.entry("TIMETZ", TIME_TZ), Map.entry("TIME WITH TIME ZONE", TIME_TZ),
            Map.entry("TIMESTAMP", TIMESTAMP), Map.entry("DATETIME", TIMESTAMP),
            Map.entry("TIMESTAMPTZ", TIMESTAMP_TZ), Map.entry("TIMESTAMP WITH TIME ZONE", TIMESTAMP_TZ),
            Map.entry("INTERVAL", INTERVAL),

            Map.entry("UUID", UUID), Map.entry("JSON", JSON),
            Map.entry("LIST", LIST), Map.entry("ARRAY", LIST),   // 고정길이 배열도 논리적으로 LIST
            Map.entry("STRUCT", STRUCT), Map.entry("MAP", MAP),
            Map.entry("ENUM", VARCHAR));
            // BIT/BITSTRING·VARINT·UNION 은 매핑하지 않는다 → OTHER → 적재 시 VARCHAR.
            // (특히 VARINT 는 HUGEINT 를 넘길 수 있어 정수 타입으로 접으면 overflow — VARCHAR 가 안전.)
}
