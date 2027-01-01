package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;

/**
 * SQL 결과 캐리어의 <b>소스 타입</b>({@link ColumnType}) → <b>DuckDB substrate 적재 타입</b> 변환의 단일 진실.
 *
 * <p>1차 타입원은 실행된 질의의 result-set metadata 이며 — 이제 그것은 {@link ColumnHeader} 에
 * 실려 도착한다 — 적재 타입 변환 규칙은 본 클래스가 소유한다.
 * 비교 의미(정밀도·타임존·날짜/시각·NULL semantics)를 보존한다.
 *
 * <p><b>적재 타입은 소스 타입이 아니다</b>. 이 매퍼의 산출물은 DuckDB 가 삼킬 수 있는
 * 형태로의 <b>의도적으로 손실적인</b> 사영이다 — nested(LIST/STRUCT/MAP)는 VARCHAR 로 접히고,
 * precision 이 DuckDB 상한을 넘는 DECIMAL 은 자릿수 예산으로 배분된다. 소스 타입 자체는 캐리어 헤더가
 * 무손실로 보존하므로, 여기서 잃는 것은 <b>적재 표현</b>이지 <b>기록</b>이 아니다.
 *
 * <p>산출값은 {@code FederationSubstrate} 의 {@code CREATE TABLE} / {@code CAST(? AS <type>)} (적재)가 문자열
 * 그대로 SQL 에 넣는다 — 통제된 토큰이어야 하는 이유다.
 *
 * <p>금지 패턴(prior-art 가 범한 실수):
 * <ul>
 *   <li>부분 문자열 매칭(`contains("INT")` — `POINT`/`MINT` 오분류) — 정확 토큰(enum)으로만 판정.</li>
 *   <li>`NUMBER`/`NUMERIC`/`BIGNUMERIC` → `DOUBLE` (정밀도 손실) — `DECIMAL(p,s)` 보존.</li>
 *   <li>`DATE`/`TIME`/`tz` → `TIMESTAMP` 뭉갬 — `DATE`/`TIME`/`TIMESTAMPTZ` 분리.</li>
 *   <li>첫 행 값 instanceof 추정 — result-set metadata(= 캐리어 헤더)만 1차 타입원.</li>
 * </ul>
 */
public final class TypeConformanceMapper {

    /** DuckDB DECIMAL 의 최대 precision (128-bit). */
    private static final int DUCKDB_MAX_DECIMAL_PRECISION = 38;

    /** precision 이 이 값 이하인 정수(scale=0)는 BIGINT 로 충분, 초과는 HUGEINT. */
    private static final int BIGINT_MAX_DIGITS = 18;

    /**
     * precision 이 DuckDB 상한을 넘어 자릿수를 배분해야 할 때, 소수부에 <b>최소한 남겨두는</b> 자릿수.
     * BigQuery {@code NUMERIC} 의 scale(9)과 같은 값 — {@code BIGNUMERIC(76,38)} 이 예산 배분 결과와
     * 동일하게 {@code DECIMAL(38,9)} 로 접히게 하는 상수다({@link #decimalType} javadoc).
     * 정밀도 미지정 DECIMAL 의 소수부 자릿수로도 쓴다.
     */
    private static final int OVERFLOW_SCALE_FLOOR = 9;

    /**
     * Oracle 이 precision/scale 미지정(floating) {@code NUMBER}·{@code FLOAT} 의 scale 로 보고하는 sentinel.
     * "소수점 위치 미지정" 이지 정수가 아니다.
     */
    private static final int ORACLE_UNSPECIFIED_SCALE = -127;

    private TypeConformanceMapper() {
    }

    /** 캐리어 헤더 → DuckDB 적재 타입. */
    public static String fromCarrier(ColumnHeader header) {
        if (header == null) {
            return "VARCHAR";
        }
        return fromCarrier(header.type(), header.precision(), header.scale());
    }

    /**
     * 소스 타입 → DuckDB 적재 타입.
     *
     * @param type      캐리어 헤더의 소스 타입. null 이면 VARCHAR(안전 접기).
     * @param precision {@code DECIMAL} 일 때만 의미. 모르면 null (Oracle 미지정 NUMBER 는 {@code 0}).
     * @param scale     {@code DECIMAL} 일 때만 의미. 모르면 null (Oracle 미지정 NUMBER 는 {@code -127}).
     */
    public static String fromCarrier(ColumnType type, Integer precision, Integer scale) {
        if (type == null) {
            return "VARCHAR";
        }
        switch (type) {
            case BOOLEAN:
                return "BOOLEAN";

            case TINYINT:
                return "TINYINT";
            case SMALLINT:
                return "SMALLINT";
            case INTEGER:
                return "INTEGER";
            case BIGINT:
                return "BIGINT";
            case HUGEINT:
                return "HUGEINT";

            case UTINYINT:
                return "UTINYINT";
            case USMALLINT:
                return "USMALLINT";
            case UINTEGER:
                return "UINTEGER";
            case UBIGINT:
                return "UBIGINT";
            case UHUGEINT:
                return "UHUGEINT";

            case DECIMAL:
                return decimalType(precision, scale);

            // ⚠️ DuckDB 의 FLOAT 는 32-bit 다 — REAL(32-bit) 을 "FLOAT" 으로, DOUBLE(64-bit) 을
            // "DOUBLE" 로 낸다. 이름이 JDBC 와 반대이므로 여기서 뒤집히면 조용히 정밀도가 바뀐다.
            case REAL:
                return "FLOAT";
            case DOUBLE:
                return "DOUBLE";

            case DATE:
                return "DATE";
            case TIME:
                return "TIME";
            case TIME_TZ:
                return "TIMETZ";
            case TIMESTAMP:
                return "TIMESTAMP";
            case TIMESTAMP_TZ:
                return "TIMESTAMPTZ";
            case INTERVAL:
                return "INTERVAL";

            case BINARY:
            case BLOB:
                return "BLOB";

            case UUID:
                return "UUID";
            case JSON:
                return "JSON";

            // nested — 조인 키가 될 수 없고, 원소 타입 없이는 DuckDB DDL 로 렌더할 수 없다
            // ("LIST" 는 유효한 타입이 아니다; "INTEGER[]" 여야 한다). VARCHAR 로 접는다 — 값은
            // 이미 JSON 텍스트로 도착하므로 CAST 가 실패하지 않는 쪽이기도 하다.
            case LIST:
            case STRUCT:
            case MAP:

            case CHAR:
            case VARCHAR:
            case CLOB:
            case OTHER:
            default:
                return "VARCHAR";
        }
    }

    /**
     * {@code DECIMAL} → DuckDB 타입.
     *
     * <ul>
     *   <li><b>정밀도 미지정</b>(precision ≤ 0, 또는 Oracle sentinel scale -127) — scale 이 양수면
     *       {@code DECIMAL(38, scale)}, 아니면 {@code DECIMAL(38, 9)}. Oracle 미지정 {@code NUMBER}(0,-127)·{@code FLOAT}(126,-127),
     *       PostgreSQL 제약 없는 {@code numeric}·집계 파생(0,0)이 여기다. 정수로 접으면 CAST 가 소수부를
     *       에러 없이 반올림하므로(123.45 → 123) 접지 않는다.</li>
     *   <li><b>scale ≤ 0</b>(precision 명시) — 소스가 정수라고 말한 것. 폭에 따라
     *       {@code BIGINT}/{@code HUGEINT} (DuckDB 기본 {@code DECIMAL(18,3)} 절단 방지).</li>
     *   <li><b>max(p,s) ≤ 38</b> — {@code DECIMAL(max(p,s), s)}. 무손실. scale 이 precision 보다 큰 소스
     *       (Oracle {@code NUMBER(3,5)}·PostgreSQL 15+ {@code numeric(3,5)})는 폭을 scale 까지 넓힌다.</li>
     *   <li><b>max(p,s) &gt; 38</b> — DuckDB 상한 초과라 <b>무손실이 불가능</b>하다. 38 자리 예산을
     *       배분한다. 정수부를 우선하되 소수부에 최소 {@value #OVERFLOW_SCALE_FLOOR} 자리를 남긴다.</li>
     * </ul>
     *
     * <p><b>예산 배분이 필요한 이유(회귀 방지)</b>: 단순히 {@code p=min(precision,38)},
     * {@code s=min(scale,38)} 로 clamp 하면 BigQuery {@code BIGNUMERIC(76,38)} 이
     * <b>{@code DECIMAL(38,38)}</b> 이 된다 — <b>정수부 0자리</b>. 1 이상의 모든 값이 CAST 에서 깨진다.
     * 그래서 clamp 가 아니라 <b>정수부 예산 타협</b>을 규칙으로 둔다.
     *
     * <p>결과 대조:
     * <pre>
     *   BQ NUMERIC    (38, 9) → DECIMAL(38,9)    무손실
     *   BQ BIGNUMERIC (76,38) → DECIMAL(38,9)    정수 29자리 + 소수 9자리
     *   Oracle NUMBER (50, 2) → DECIMAL(38,2)    정수 36자리 (요구 48자리 중)
     *   Oracle NUMBER ( 3, 5) → DECIMAL(5,5)     무손실 (0.00123)
     *   Oracle NUMBER ( 0,-127) → DECIMAL(38,9)  미지정 — 정수로 접지 않는다
     *   Oracle FLOAT  (126,-127) → DECIMAL(38,9)  〃
     *   PG numeric    ( 0,  0) → DECIMAL(38,9)  〃 (제약 없는 numeric·SUM/AVG 파생)
     * </pre>
     */
    private static String decimalType(Integer precisionBox, Integer scaleBox) {
        int precision = precisionBox != null ? precisionBox : 0;
        int scale = scaleBox != null ? scaleBox : 0;

        if (precision <= 0 || scale == ORACLE_UNSPECIFIED_SCALE) {
            // 정밀도 미지정. 정수로 접으면 DuckDB CAST 가 소수부를 에러 없이 반올림한다.
            // scale 이 양수면 그것만 믿고 최대 폭으로, 아니면 예산 규칙의 소수부 바닥(정수 29 + 소수 9).
            int s = scale > 0 ? clampScale(scale) : OVERFLOW_SCALE_FLOOR;
            return "DECIMAL(" + DUCKDB_MAX_DECIMAL_PRECISION + "," + s + ")";
        }
        if (scale <= 0) {
            // 소스가 명시한 정수(음수 scale = 10의 거듭제곱 반올림) — 정수성 보존.
            return precision <= BIGINT_MAX_DIGITS ? "BIGINT" : "HUGEINT";
        }
        // Oracle NUMBER·PostgreSQL 15+ numeric 은 scale > precision 을 허용한다(NUMBER(3,5) 는 0.00123 을 담는다).
        // DuckDB 는 scale > width 를 거부하므로 폭을 scale 까지 넓힌다 — scale 을 precision 으로 줄이면
        // 0.00123 이 에러 없이 0.001 로 실린다.
        int width = Math.max(precision, scale);
        if (width <= DUCKDB_MAX_DECIMAL_PRECISION) {
            return "DECIMAL(" + width + "," + scale + ")";
        }

        // 폭 > 38 — 무손실 불가. 38자리 예산 배분.
        //   정수부 우선: 필요한 정수부(precision - scale)를 먼저 확보하되,
        //   소수부가 전멸(DECIMAL(38,0))하지 않게 정수부 몫을 (38 - SCALE_FLOOR) 로 상한한다.
        //   그 결과 정수부는 절대 0자리가 되지 않는다 → DECIMAL(38,38) 함정 차단.
        int desiredIntegerDigits = Math.max(1, width - scale);
        int integerBudget = Math.min(desiredIntegerDigits,
                DUCKDB_MAX_DECIMAL_PRECISION - OVERFLOW_SCALE_FLOOR);
        int s = Math.min(scale, DUCKDB_MAX_DECIMAL_PRECISION - integerBudget);
        return "DECIMAL(" + DUCKDB_MAX_DECIMAL_PRECISION + "," + s + ")";
    }

    private static int clampScale(int scale) {
        if (scale < 0) {
            return 0;
        }
        return Math.min(scale, DUCKDB_MAX_DECIMAL_PRECISION);
    }
}
