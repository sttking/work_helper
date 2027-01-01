package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.google.cloud.bigquery.LegacySQLTypeName;
import com.google.cloud.bigquery.StandardSQLTypeName;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

import static com.daquv.quvi.service.sql.ProxyWireTypeResolver.TypeVocabulary.AUTO;
import static com.daquv.quvi.service.sql.ProxyWireTypeResolver.TypeVocabulary.CARRIER;
import static com.daquv.quvi.service.sql.ProxyWireTypeResolver.TypeVocabulary.NATIVE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — custom wire {@code columns[].type} 4형태(캐리어 토큰 / JDBC 숫자 코드 /
 *  {@code java.sql.Types} 상수 이름 / 벤더 원문명) 및 시각 값 2형태 수용 계약. 2026-07-28 Oracle
 *  gateway type=DATE + "2026-06-16 09:00:00.0" 로 DateTimeParseException(index 10) 이 난 건이 계기.
 *
 * <p>회귀 방지만이 아니라 <b>quvi↔custom gateway seam 의 입력 계약 자체</b>가 대상이다 — gateway 가
 * 계약 준수 토큰을 보내든(A), JDBC 코드를 그대로 싣든(B), 그 코드의 이름을 싣든(B'), Oracle 원문명을
 * 싣든(C) 같은 캐리어 타입이 나와야 하고, 벤더 지식이 {@link ProxyWireTypeResolver} 밖으로 새지
 * 않아야 한다.
 *
 * <p>특히 B' 는 <b>우리 토큰 19개가 JDBC 표준이 아니라는 사실</b>에서 나온다 — {@code TIME_TZ}/
 * {@code TIMESTAMP_TZ} 는 우리가 줄인 이름이고 {@code NUMERIC}/{@code FLOAT}/{@code NCHAR} 등은
 * 우리가 접어서 뺐다. gateway 가 성실하게 JDBC 이름을 쓸수록 깨지는 비대칭이 없어야 한다.
 *
 * Rule: PX-C6, PX-C7, PX-C9
 */
class ProxyWireTypeResolverTest {

    @Nested
    @DisplayName("형태 B — java.sql.Types 숫자 코드")
    class JdbcCodes {

        @Test
        @DisplayName("숫자 코드는 fromJdbc 로 해석된다")
        void resolvesNumericJdbcCodes() {
            // Given: api-q 가 getColumnType() 값을 그대로 실은 형태
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, Types.TIMESTAMP))
                    .isEqualTo(ColumnType.TIMESTAMP);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, Types.VARCHAR))
                    .isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, 2))   // NUMERIC
                    .isEqualTo(ColumnType.DECIMAL);
        }

        @Test
        @DisplayName("음수 코드도 해석된다 — NVARCHAR(-9)/BIGINT(-5)")
        void resolvesNegativeJdbcCodes() {
            // Given: java.sql.Types 의 절반이 음수다 (BIT=-7, TINYINT=-6, BIGINT=-5, NVARCHAR=-9 …)
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, -9))
                    .isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, -5))
                    .isEqualTo(ColumnType.BIGINT);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, Types.NCHAR))
                    .isEqualTo(ColumnType.CHAR);
        }

        @Test
        @DisplayName("숫자 경로는 벤더표를 타지 않는다 — Oracle 이어도 Types.DATE(91) 는 DATE 그대로")
        void numericPathIgnoresVendorPromotion() {
            // Given: Types.DATE 는 어느 벤더든 진짜 날짜-only 다. 문자열 "DATE" 와 달리 승격하면 틀린다.
            // When
            ColumnType type = ProxyWireTypeResolver.resolve(DbType.ORACLE, Types.DATE);

            // Then
            assertThat(type).isEqualTo(ColumnType.DATE);
            assertThat(type).isNotEqualTo(ColumnType.TIMESTAMP);
        }

        @Test
        @DisplayName("미지 숫자 코드는 OTHER — 정수가 아니거나 int 범위를 넘으면 해석 실패(null)")
        void unknownNumericCodes() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, 999999)).isEqualTo(ColumnType.OTHER);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, new BigInteger("99999999999999999999")))
                    .isNull();
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, 93.5)).isNull();
        }

        @Test
        @DisplayName("숫자만 든 문자열은 코드가 아니다 — 어느 표에도 없는 토큰이라 접힌다(null)")
        void digitStringIsNotACode() {
            // Given: JSON 숫자만 Types 코드다. "93" 은 캐리어 토큰·Types 이름·벤더 원문명 어디에도 없다
            // When / Then
            for (ProxyWireTypeResolver.TypeVocabulary v : ProxyWireTypeResolver.TypeVocabulary.values()) {
                assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "93", v)).as("vocab=%s", v).isNull();
                assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, " -5 ", v)).as("vocab=%s", v).isNull();
            }
        }
    }

    @Nested
    @DisplayName("형태 B' — java.sql.Types 상수 이름 (숫자와 같은 신호의 다른 표기법)")
    class JdbcTypeNames {

        @Test
        @DisplayName("우리가 줄인 두 이름의 JDBC 원명도 받는다 — 이게 함정이었다")
        void acceptsFullJdbcTimezoneNames() {
            // Given: 우리 토큰 TIMESTAMP_TZ / TIME_TZ 는 JDBC 이름을 줄인 것이다.
            //        gateway 가 "표준대로" 옮기면 아래 이름이 나온다.
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "TIMESTAMP_WITH_TIMEZONE"))
                    .isEqualTo(ColumnType.TIMESTAMP_TZ);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "TIME_WITH_TIMEZONE"))
                    .isEqualTo(ColumnType.TIME_TZ);
        }

        @Test
        @DisplayName("우리 목록에서 접어 뺀 JDBC 이름들도 받는다")
        void acceptsFoldedJdbcNames() {
            // Given: NUMERIC/FLOAT/NCHAR/NVARCHAR/BIT/VARBINARY 는 우리 19개 목록에 없다
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "NUMERIC")).isEqualTo(ColumnType.DECIMAL);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "FLOAT")).isEqualTo(ColumnType.DOUBLE);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "NCHAR")).isEqualTo(ColumnType.CHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "NVARCHAR")).isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "LONGVARCHAR")).isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "BIT")).isEqualTo(ColumnType.BOOLEAN);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "VARBINARY")).isEqualTo(ColumnType.BINARY);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "ARRAY")).isEqualTo(ColumnType.LIST);
        }

        @Test
        @DisplayName("property — 모든 java.sql.Types 상수는 '이름'과 '숫자'가 같은 답을 낸다")
        void everyJdbcNameAgreesWithItsCode() throws IllegalAccessException {
            // Given: 이름 표기법은 숫자 표기법과 정의상 어긋날 수 없어야 한다.
            //        (해석이 fromJdbc 한 함수로 수렴하므로 — 손으로 옮겨적은 표가 없다)
            for (Field f : Types.class.getFields()) {
                if (f.getType() != int.class) {
                    continue;
                }
                int code = f.getInt(null);

                // When: dialect 중립 DbSource 에서 이름으로 해석
                ColumnType byName = ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, f.getName());

                // Then: 숫자로 해석한 것과 같다 — 예외 없음
                assertThat(byName)
                        .as("Types.%s (=%d)", f.getName(), code)
                        .isEqualTo(ColumnType.fromJdbc(code));
            }
        }

        @Test
        @DisplayName("property — ORACLE 에서 이름↔숫자가 갈리는 지점은 DATE 하나뿐이다")
        void oracleDivergesFromJdbcOnlyAtDate() throws IllegalAccessException {
            // Given: 벤더 단계가 켜지는 유일한 dialect. 갈리는 지점이 늘면 벤더표가 번진 것이다.
            List<String> diverged = new ArrayList<>();
            for (Field f : Types.class.getFields()) {
                if (f.getType() != int.class) {
                    continue;
                }
                ColumnType byName = ProxyWireTypeResolver.resolve(DbType.ORACLE, f.getName());
                if (byName != ColumnType.fromJdbc(f.getInt(null))) {
                    diverged.add(f.getName());
                }
            }

            // Then: DATE 하나뿐이다. Oracle DATE 는 시분초를 포함하고 드라이버도 런타임에
            //       (mapDateToTimestamp=true 기본값) TIMESTAMP(93)로 보고하므로 승격이 맞다.
            //       나머지는 전부 드라이버 표를 그대로 따르므로 갈릴 수 없다 — 갈리는 항목이 늘면
            //       벤더 표에 근거 없는 손질이 들어간 것이다.
            assertThat(diverged).containsExactly("DATE");
        }
    }

    @Nested
    @DisplayName("형태 A — 캐리어 토큰 (계약 정본, 불변)")
    class StandardTokens {

        @Test
        @DisplayName("표준 토큰은 dialect 와 무관하게 그대로 해석된다")
        void standardTokensAreDialectIndependent() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "TIMESTAMP"))
                    .isEqualTo(ColumnType.TIMESTAMP);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "VARCHAR"))
                    .isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MYSQL, "TIMESTAMP_TZ"))
                    .isEqualTo(ColumnType.TIMESTAMP_TZ);
            assertThat(ProxyWireTypeResolver.resolve(null, "BLOB"))
                    .isEqualTo(ColumnType.BLOB);
        }

        @Test
        @DisplayName("대소문자·공백은 정규화된다")
        void tokensAreCaseAndWhitespaceInsensitive() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "  varchar "))
                    .isEqualTo(ColumnType.VARCHAR);
        }

        @Test
        @DisplayName("빈 값/null 은 해석 실패(null) — 호출자가 warn + OTHER")
        void blankIsUnresolved() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, null)).isNull();
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "   ")).isNull();
        }
    }

    @Nested
    @DisplayName("형태 C — 벤더 원문명 (Oracle 한정, 한시 수용)")
    class VendorTokens {

        @Test
        @DisplayName("Oracle DATE 는 표준 토큰보다 먼저 TIMESTAMP 로 승격된다 (2단)")
        void oracleDateIsPromotedToTimestamp() {
            // Given: Oracle DATE 는 항상 시분초를 포함하고, Oracle 에 날짜-only 타입은 없다
            // When
            ColumnType type = ProxyWireTypeResolver.resolve(DbType.ORACLE, "DATE");

            // Then
            assertThat(type).isEqualTo(ColumnType.TIMESTAMP);
        }

        @Test
        @DisplayName("Tibero DATE 도 선언이 없으면 TIMESTAMP 로 승격되고, carrier 선언이면 DATE 그대로다")
        void tiberoDateSharesOracleException() {
            // Given: Tibero 는 oracle dialect 로 읽히고 DATE 가 시분초를 든다
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.TIBERO, "DATE", AUTO)).isEqualTo(ColumnType.TIMESTAMP);
            assertThat(ProxyWireTypeResolver.resolve(DbType.TIBERO, "DATE", CARRIER)).isEqualTo(ColumnType.DATE);
        }

        @Test
        @DisplayName("Oracle 원문 타입명이 캐리어 어휘로 매핑된다")
        void oracleVendorTypes() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "VARCHAR2")).isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "NVARCHAR2")).isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "NUMBER")).isEqualTo(ColumnType.DECIMAL);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "FLOAT")).isEqualTo(ColumnType.DOUBLE);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "BINARY_FLOAT")).isEqualTo(ColumnType.REAL);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "BINARY_DOUBLE")).isEqualTo(ColumnType.DOUBLE);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "RAW")).isEqualTo(ColumnType.BINARY);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "NCLOB")).isEqualTo(ColumnType.CLOB);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "TIMESTAMP WITH LOCAL TIME ZONE"))
                    .isEqualTo(ColumnType.TIMESTAMP);

            // 아래 넷은 드라이버(ojdbc11 OracleType)가 보고한 값을 그대로 따른 것 — 직관과 다를 수 있으나
            // JDBC 직결 경로와 일치시키는 쪽이 우선이다.
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "LONG RAW"))
                    .as("Types.LONGVARBINARY(-4) — BLOB 아님").isEqualTo(ColumnType.BINARY);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "LONG"))
                    .as("Types.LONGVARCHAR(-1) — CLOB 아님").isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "XMLTYPE"))
                    .as("Types.SQLXML(2009) → fromJdbc = OTHER").isEqualTo(ColumnType.OTHER);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "ROWID"))
                    .as("Types.ROWID(-8) → fromJdbc = OTHER").isEqualTo(ColumnType.OTHER);
        }

        @Test
        @DisplayName("파라미터 구간은 분해된다 — 부분 문자열 매칭이 아니다")
        void typeParametersAreStripped() {
            // Given: 괄호 안 파라미터를 떼어낸 뒤 남은 이름을 '정확 토큰'으로 조회한다
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "NUMBER(10,2)"))
                    .isEqualTo(ColumnType.DECIMAL);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "TIMESTAMP(6) WITH TIME ZONE"))
                    .isEqualTo(ColumnType.TIMESTAMP_TZ);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "VARCHAR2(50 BYTE)"))
                    .isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "INTERVAL DAY(2) TO SECOND(6)"))
                    .isEqualTo(ColumnType.INTERVAL);
        }

        @Test
        @DisplayName("벤더 지식이 다른 dialect 로 새지 않는다")
        void vendorKnowledgeDoesNotLeak() {
            // Given: Oracle 표는 Oracle DbSource 에서만 유효해야 한다
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "VARCHAR2")).isNull();
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "NUMBER")).isNull();
            assertThat(ProxyWireTypeResolver.resolve(DbType.MSSQL, "DATE")).isEqualTo(ColumnType.DATE);
            assertThat(ProxyWireTypeResolver.resolve(DbType.BIGQUERY, "DATE")).isEqualTo(ColumnType.DATE);
        }

        @Test
        @DisplayName("다른 dialect 벤더 표도 산다 — PG/MySQL/MSSQL 대표 토큰")
        void otherDialectVendorTables() {
            // Given: 드라이버 실측 표 (ProxyWireTypeResolver 의 VENDOR_TYPES — 출처는 그 클래스 javadoc)
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "INT4")).isEqualTo(ColumnType.INTEGER);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "BYTEA")).isEqualTo(ColumnType.BINARY);
            assertThat(ProxyWireTypeResolver.resolve(DbType.POSTGRESQL, "BPCHAR")).isEqualTo(ColumnType.CHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MYSQL, "TINYTEXT")).isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MYSQL, "MEDIUMINT")).isEqualTo(ColumnType.INTEGER);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MSSQL, "NTEXT")).isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MSSQL, "DATETIMEOFFSET")).isEqualTo(ColumnType.TIMESTAMP_TZ);
            assertThat(ProxyWireTypeResolver.resolve(DbType.BIGQUERY, "INT64")).isEqualTo(ColumnType.BIGINT);
        }

        @Test
        @DisplayName("BigQuery 원문명은 SDK 가 아는 모든 이름에서 직결 경로와 같은 타입이 된다")
        void bigQueryNativeNamesAgreeWithDirectPath() {
            // Given: SDK 는 타입 코드를 보고하지 않아, 직결 경로의 매핑이 BigQuery 쪽 정본이다
            List<String> names = new ArrayList<>();
            for (StandardSQLTypeName type : StandardSQLTypeName.values()) {
                names.add(type.name());
            }
            for (LegacySQLTypeName type : LegacySQLTypeName.values()) {
                names.add(type.name());
            }

            // When / Then
            for (String name : names) {
                assertThat(ProxyWireTypeResolver.resolve(DbType.BIGQUERY, name, NATIVE))
                        .as(name)
                        .isEqualTo(BigQueryService.columnTypeOf(name));
            }
            assertThat(ProxyWireTypeResolver.resolve(DbType.BIGQUERY, "BYTES", NATIVE)).isEqualTo(ColumnType.BLOB);
        }

        @Test
        @DisplayName("MariaDB 는 MySQL 표를 공유한다")
        void mariaSharesMysqlTable() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.MARIA, "LONGTEXT")).isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MARIA, "MEDIUMINT")).isEqualTo(ColumnType.INTEGER);
        }

        @Test
        @DisplayName("UNSIGNED 접미는 정규화된다 — 부호는 캐리어 어휘가 표현하지 않는다")
        void unsignedSuffixIsStripped() {
            // Given: MySQL 드라이버도 INT 와 INT UNSIGNED 를 같은 Types.INTEGER 로 보고한다
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.MYSQL, "INT UNSIGNED")).isEqualTo(ColumnType.INTEGER);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MYSQL, "BIGINT UNSIGNED")).isEqualTo(ColumnType.BIGINT);
        }
    }

    @Nested
    @DisplayName("어휘 충돌 — meta.typeVocabulary 가 없으면 못 가르는 토큰들")
    class VocabularyCollisions {

        @Test
        @DisplayName("MSSQL TIMESTAMP — native 선언이 있어야 rowversion(BINARY)으로 읽는다")
        void mssqlTimestampIsRowversionOnlyWhenNativeDeclared() {
            // Given: MSSQL 의 TIMESTAMP 는 시각이 아니라 8바이트 행 version 이다(드라이버도 BINARY 로 보고).
            //        그러나 캐리어 토큰 TIMESTAMP 도 같은 철자라 선언 없이는 가를 수 없다.
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.MSSQL, "TIMESTAMP", NATIVE))
                    .isEqualTo(ColumnType.BINARY);
            // 선언이 없으면 캐리어 해석을 유지한다 — 계약을 지킨 gateway 를 깨뜨리지 않는 쪽
            assertThat(ProxyWireTypeResolver.resolve(DbType.MSSQL, "TIMESTAMP", AUTO))
                    .isEqualTo(ColumnType.TIMESTAMP);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MSSQL, "TIMESTAMP", CARRIER))
                    .isEqualTo(ColumnType.TIMESTAMP);
        }

        @Test
        @DisplayName("BigQuery/Databricks TIMESTAMP — native 면 instant(TIMESTAMP_TZ)")
        void instantTimestamps() {
            // Given: BQ·Spark 의 TIMESTAMP 는 UTC instant 라 TZ 를 잃으면 안 된다
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.BIGQUERY, "TIMESTAMP", NATIVE))
                    .isEqualTo(ColumnType.TIMESTAMP_TZ);
            assertThat(ProxyWireTypeResolver.resolve(DbType.DATABRICKS, "TIMESTAMP", NATIVE))
                    .isEqualTo(ColumnType.TIMESTAMP_TZ);
            assertThat(ProxyWireTypeResolver.resolve(DbType.BIGQUERY, "TIMESTAMP", AUTO))
                    .isEqualTo(ColumnType.TIMESTAMP);
        }

        @Test
        @DisplayName("Snowflake REAL 은 64-bit — native 면 DOUBLE")
        void snowflakeRealIs64Bit() {
            // Given: Snowflake 의 REAL/FLOAT4 는 이름과 달리 전부 64-bit 다
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.SNOWFLAKE, "REAL", NATIVE))
                    .isEqualTo(ColumnType.DOUBLE);
            assertThat(ProxyWireTypeResolver.resolve(DbType.SNOWFLAKE, "FLOAT4", NATIVE))
                    .isEqualTo(ColumnType.DOUBLE);
        }

        @Test
        @DisplayName("MySQL FLOAT — 선언 없으면 넓은 쪽(DOUBLE). 정밀도는 넓히는 게 안전하다")
        void mysqlFloatWidensWhenUndeclared() {
            // Given: MySQL FLOAT 는 32-bit 지만 JDBC 상수 FLOAT 는 64-bit 다. 모호하면 넓은 쪽이 안전 —
            //        좁게 잡았다가 실제가 64-bit 면 federation 적재에서 정밀도가 소실된다(반대는 무해).
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.MYSQL, "FLOAT", AUTO))
                    .isEqualTo(ColumnType.DOUBLE);
            assertThat(ProxyWireTypeResolver.resolve(DbType.MYSQL, "FLOAT", NATIVE))
                    .isEqualTo(ColumnType.REAL);
        }

        @Test
        @DisplayName("carrier/jdbc 선언은 벤더 표를 아예 보지 않는다")
        void declaredVocabularySkipsVendorTable() {
            // Given: 선언을 신뢰한다 — 선언해놓고 벤더 이름을 보내면 그건 gateway 버그다
            // When / Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "VARCHAR2", CARRIER)).isNull();
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, "VARCHAR2", NATIVE))
                    .isEqualTo(ColumnType.VARCHAR);
        }

        @Test
        @DisplayName("숫자 코드는 어느 어휘에서도 벤더 보정을 받지 않는다")
        void numericIsVocabularyIndependent() {
            // Given: Types.DATE(91) 은 어느 벤더·어느 어휘에서도 진짜 날짜-only 다
            for (ProxyWireTypeResolver.TypeVocabulary v : ProxyWireTypeResolver.TypeVocabulary.values()) {
                assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, Types.DATE, v))
                        .as("vocab=%s", v)
                        .isEqualTo(ColumnType.DATE);
            }
        }

        @Test
        @DisplayName("meta 값 파싱 — 미지 값/null 은 AUTO")
        void vocabularyParsing() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.TypeVocabulary.from("native")).isEqualTo(NATIVE);
            // "jdbc" 는 CARRIER 의 동의어다 — 표준 어휘라는 점에서 판정이 같아 값을 나누지 않는다
            assertThat(ProxyWireTypeResolver.TypeVocabulary.from(" JDBC ")).isEqualTo(CARRIER);
            assertThat(ProxyWireTypeResolver.TypeVocabulary.from("Carrier")).isEqualTo(CARRIER);
            assertThat(ProxyWireTypeResolver.TypeVocabulary.from(null)).isEqualTo(AUTO);
            assertThat(ProxyWireTypeResolver.TypeVocabulary.from("몰라요")).isEqualTo(AUTO);
        }
    }

    @Nested
    @DisplayName("값 — 시각 문자열 2형태")
    class TemporalValues {

        @Test
        @DisplayName("공백 구분자는 'T' 로 정규화된다")
        void spaceSeparatorBecomesT() {
            // Given: JDBC Timestamp.toString() 형태
            // When
            String normalized = ProxyWireTypeResolver.normalizeTemporal(
                    "2026-06-16 09:00:00.0", ColumnType.TIMESTAMP);

            // Then
            assertThat(normalized).isEqualTo("2026-06-16T09:00:00.0");
        }

        @Test
        @DisplayName("ISO 입력은 변형되지 않는다")
        void isoInputUnchanged() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.normalizeTemporal("2026-06-16T09:00:00", ColumnType.TIMESTAMP))
                    .isEqualTo("2026-06-16T09:00:00");
            assertThat(ProxyWireTypeResolver.normalizeTemporal("2026-06-16", ColumnType.DATE))
                    .isEqualTo("2026-06-16");
            assertThat(ProxyWireTypeResolver.normalizeTemporal("2026-06-16T09:00:00+09:00", ColumnType.TIMESTAMP_TZ))
                    .isEqualTo("2026-06-16T09:00:00+09:00");
        }

        @Test
        @DisplayName("TIMESTAMP 인데 날짜만 오면 자정을 보충한다")
        void dateOnlyTimestampGetsMidnight() {
            // Given: Oracle DATE 컬럼이 자정 값을 날짜만으로 실어 보내는 경우
            // When / Then
            assertThat(ProxyWireTypeResolver.normalizeTemporal("2026-06-16", ColumnType.TIMESTAMP))
                    .isEqualTo("2026-06-16T00:00:00");
        }

        @Test
        @DisplayName("null 은 자리를 지킨다")
        void nullPassesThrough() {
            // Given / When / Then
            assertThat(ProxyWireTypeResolver.normalizeTemporal(null, ColumnType.TIMESTAMP)).isNull();
        }
    }

    @Nested
    @DisplayName("WireColumn 역직렬화 — type 이 문자열이든 숫자든 파싱된다")
    class WireColumnDeserialization {

        @Test
        @DisplayName("{\"type\":93} 은 코드, {\"type\":\"VARCHAR\"} 는 토큰, {\"type\":\"93\"} 은 접힌다")
        void scalarShapesKeepTheirJsonKind() throws JsonProcessingException {
            // Given
            String numeric = "{\"name\":\"closed_at\",\"type\":93}";
            String textual = "{\"name\":\"dept_nm\",\"type\":\"VARCHAR\"}";
            String digitString = "{\"name\":\"closed_at\",\"type\":\"93\"}";

            // When
            ProxyService.WireColumn fromNumeric =
                    JsonMappers.DEFAULT.readValue(numeric, ProxyService.WireColumn.class);
            ProxyService.WireColumn fromTextual =
                    JsonMappers.DEFAULT.readValue(textual, ProxyService.WireColumn.class);
            ProxyService.WireColumn fromDigitString =
                    JsonMappers.DEFAULT.readValue(digitString, ProxyService.WireColumn.class);

            // Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, fromNumeric.getType()))
                    .isEqualTo(ColumnType.TIMESTAMP);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, fromTextual.getType()))
                    .isEqualTo(ColumnType.VARCHAR);
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, fromDigitString.getType())).isNull();
        }

        @Test
        @DisplayName("type 누락 → 해석 실패(null) (호출자가 warn + OTHER)")
        void missingTypeIsNull() throws JsonProcessingException {
            // Given
            String json = "{\"name\":\"x\"}";

            // When
            ProxyService.WireColumn col =
                    JsonMappers.DEFAULT.readValue(json, ProxyService.WireColumn.class);

            // Then
            assertThat(ProxyWireTypeResolver.resolve(DbType.ORACLE, col.getType())).isNull();
        }
    }
}
