package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.zaxxer.hikari.HikariConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — 조회 풀·진단 풀·야자 execute 격리 풀이 함께 쓰는 방언 설정의
 * input→output. 방언 분기가 풀마다 복제돼 있던 것을 한 벌로 합친 자리라, 여기가 틀리면 모든 풀이
 * 같이 틀린다.
 *
 * Rule: DB-I1, DB-I5, DB-C7, FED-I2
 */
class JdbcDialectConfigTest {

    private static DbSource.DbSourceBuilder server(DbType dbType) {
        return DbSource.builder().id(1L).dbType(dbType)
                .host("db.local").port(1234).databaseName("sales").dbUserId("u").dbUserPw("p");
    }

    @Test
    @DisplayName("MySQL 연결 속성은 스키마를 지정한 연결에만 걸린다 — 스키마 없는 연결은 지금도 이 속성 없이 풀이 만들어진다")
    void mysqlDriverPropertiesAreSetOnlyWhenASchemaIsGiven() {
        HikariConfig withSchema = JdbcDialectConfig.forConnection(server(DbType.MYSQL).schemaName("sales").build(), 60_001);
        HikariConfig withoutSchema = JdbcDialectConfig.forConnection(server(DbType.MYSQL).build(), 60_001);

        assertThat(withSchema.getDataSourceProperties())
                .containsEntry("characterEncoding", "utf8").containsEntry("autoReconnect", "true");
        assertThat(withoutSchema.getDataSourceProperties()).doesNotContainKeys("characterEncoding", "autoReconnect");
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"MYSQL", "MARIA"})
    @DisplayName("MySQL·MariaDB 의 TINYINT(1) 은 정수로 읽힌다 — 스키마가 있든 없든 모든 연결에서. 드라이버 기본값이면 0~3 코드가 false/true 로 접힌다")
    void mysqlTinyint1IsReadAsAnIntegerOnEveryConnection(DbType dbType) {
        HikariConfig withSchema = JdbcDialectConfig.forConnection(server(dbType).schemaName("sales").build(), 60_001);
        HikariConfig withoutSchema = JdbcDialectConfig.forConnection(server(dbType).build(), 0);

        assertThat(withSchema.getDataSourceProperties()).containsEntry("tinyInt1isBit", "false");
        assertThat(withoutSchema.getDataSourceProperties()).containsEntry("tinyInt1isBit", "false");
    }

    @Test
    @DisplayName("MySQL 은 스키마가 있어도 TLS 를 끄지 않는다 — 드라이버 기본값이면 서버가 TLS 를 내줄 때 암호화한다")
    void mysqlDoesNotTurnTlsOff() {
        HikariConfig withSchema = JdbcDialectConfig.forConnection(server(DbType.MYSQL).schemaName("sales").build(), 60_001);

        assertThat(withSchema.getDataSourceProperties()).doesNotContainKeys("useSSL", "sslMode");
        assertThat(withSchema.getJdbcUrl()).doesNotContainIgnoringCase("ssl");
    }

    @Test
    @DisplayName("MSSQL 은 암호화하고 서버 인증서를 검증한다 — 검증을 넘기는 것은 배포가 켠 때뿐이고 그때도 암호화는 남는다")
    void mssqlEncryptsAndVerifiesUnlessTheDeploymentOptsOut() {
        HikariConfig byDefault = JdbcDialectConfig.forConnection(server(DbType.MSSQL).build(), 60_001);

        assertThat(byDefault.getJdbcUrl()).isEqualTo("jdbc:sqlserver://db.local:1234;databaseName=sales");
        assertThat(byDefault.getDataSourceProperties())
                .containsEntry("encrypt", "true").containsEntry("trustServerCertificate", "false");

        HikariConfig optedOut = new HikariConfig();
        JdbcDialectConfig.applyTransportSecurity(optedOut, DbType.MSSQL, true);
        assertThat(optedOut.getDataSourceProperties())
                .containsEntry("encrypt", "true").containsEntry("trustServerCertificate", "true");
    }

    @Test
    @DisplayName("MSSQL 은 session 기본 schema 를 걸 수 없어 승인한 쓰기를 문장에서 한정한다 — 드라이버가 모르는 연결 속성에 맡기지 않는다")
    void mssqlQualifiesTheSchemaInSqlInsteadOfAnIgnoredDriverProperty() {
        HikariConfig withSchema = JdbcDialectConfig.forConnection(server(DbType.MSSQL).schemaName("sales").build(), 0);

        assertThat(JdbcDialectConfig.qualifiesSchemaInSql(DbType.MSSQL)).isTrue();
        assertThat(withSchema.getDataSourceProperties()).doesNotContainKey("defaultSchema");
        assertThat(withSchema.getConnectionInitSql()).isNull();
    }

    @Test
    @DisplayName("ClickHouse 는 Writes 를 켠 DB Source 에서 응답을 압축하지 않는다 — DDL·INSERT 의 빈 응답을 드라이버가 gzip 으로 풀다 실패한다")
    void clickHouseDoesNotCompressWhereWritesAreOn() {
        DbSource writable = server(DbType.CLICKHOUSE).build();
        writable.applyWrites(true);

        assertThat(JdbcDialectConfig.forConnection(writable, 0).getDataSourceProperties())
                .containsEntry("compress", "false").doesNotContainKey("compress_algorithm");
        assertThat(JdbcDialectConfig.forConnection(server(DbType.CLICKHOUSE).build(), 0).getDataSourceProperties())
                .containsEntry("compress_algorithm", "gzip").doesNotContainKey("compress");
        assertThat(ConnectionPoolCache.fingerprintOf(writable))
                .isNotEqualTo(ConnectionPoolCache.fingerprintOf(server(DbType.CLICKHOUSE).build()));
    }

    @Test
    @DisplayName("Oracle 은 SID 가 있으면 콜론 형태, 없으면 Service Name 형태로 붙는다")
    void oracleUrlPrefersSidOverServiceName() {
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.ORACLE).build()))
                .isEqualTo("jdbc:oracle:thin:@db.local:1234/sales");
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.ORACLE).sid(" ORCL ").build()))
                .isEqualTo("jdbc:oracle:thin:@db.local:1234:ORCL");
    }

    @Test
    @DisplayName("Tibero 는 DB 이름 하나를 콜론 형태로 싣는다 — SID 슬롯은 읽지 않는다")
    void tiberoUrlUsesDatabaseNameOnly() {
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.TIBERO).sid("IGNORED").build()))
                .isEqualTo("jdbc:tibero:thin:@db.local:1234:sales");
    }

    @Test
    @DisplayName("Db2 와 Redshift 는 //host:port/db 형태다 — 드라이버 jar 를 넣으면 붙는다는 말이 참이려면 좌표가 조립돼야 한다")
    void db2AndRedshiftUrlsUseHostPortDatabase() {
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.DB2).build()))
                .isEqualTo("jdbc:db2://db.local:1234/sales");
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.REDSHIFT).build()))
                .isEqualTo("jdbc:redshift://db.local:1234/sales");
    }

    @Test
    @DisplayName("Db2 는 FROM 없는 SELECT 를 받지 않는다 — 연결 확인 질의가 SYSDUMMY1 을 쓴다")
    void db2ProbeQueryNeedsAFromClause() {
        assertThat(JdbcDialectConfig.probeQuery(DbType.DB2)).isEqualTo("SELECT 1 FROM SYSIBM.SYSDUMMY1");
        assertThat(JdbcDialectConfig.probeQuery(DbType.REDSHIFT)).isEqualTo("SELECT 1");
    }

    @Test
    @DisplayName("테이블 없는 SELECT 의 FROM 절은 Oracle 계열 DUAL, Db2 SYSDUMMY1, 나머지는 없다")
    void scalarFromClauseFollowsDialect() {
        assertThat(JdbcDialectConfig.scalarFromClause(DbType.ORACLE)).isEqualTo(" FROM DUAL");
        assertThat(JdbcDialectConfig.scalarFromClause(DbType.TIBERO)).isEqualTo(" FROM DUAL");
        assertThat(JdbcDialectConfig.scalarFromClause(DbType.DB2)).isEqualTo(" FROM SYSIBM.SYSDUMMY1");
        assertThat(JdbcDialectConfig.scalarFromClause(DbType.POSTGRESQL)).isEmpty();
    }

    @Test
    @DisplayName("jConnect 는 같아도 DB 자리가 다르다 — ASE 는 경로, IQ 는 ServiceName. 비어 있으면 뺀다")
    void sybaseFamilyUrlsUseJConnectFormat() {
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.SYBASE).build()))
                .isEqualTo("jdbc:sybase:Tds:db.local:1234/sales");
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.SAP_IQ).build()))
                .isEqualTo("jdbc:sybase:Tds:db.local:1234?ServiceName=sales");
        for (DbType dbType : List.of(DbType.SYBASE, DbType.SAP_IQ)) {
            assertThat(JdbcDialectConfig.jdbcUrl(server(dbType).databaseName(" ").build()))
                    .as(dbType.name())
                    .isEqualTo("jdbc:sybase:Tds:db.local:1234");
        }
    }

    @Test
    @DisplayName("배포처 공급 드라이버는 클래스패스에 없으면 직결이 닫힌다 — 번들 드라이버는 늘 열린다")
    void runtimeDriverIsReachableOnlyWhenOnTheClasspath() {
        // jConnect 는 테스트 클래스패스에 없다(Central 에 없는 SAP 상용 jar).
        assertThat(DbType.SYBASE.directDriver()).isEqualTo(DbType.DirectDriver.RUNTIME);
        assertThat(JdbcDialectConfig.hasDirectDriver(DbType.SYBASE)).isFalse();
        assertThat(JdbcDialectConfig.hasDirectDriver(DbType.SAP_IQ)).isFalse();

        // Tibero 드라이버도 배포처가 넣는다 — 테스트 클래스패스에는 없다.
        assertThat(DbType.TIBERO.directDriver()).isEqualTo(DbType.DirectDriver.RUNTIME);
        assertThat(JdbcDialectConfig.runtimeDriverJar(DbType.TIBERO)).isEqualTo("tibero6-jdbc.jar");
        assertThat(JdbcDialectConfig.hasDirectDriver(DbType.TIBERO)).isFalse();

        // Redshift 드라이버도 배포처가 넣는다(Apache-2.0 이지만 번들하지 않는다) — 테스트 클래스패스에는 없다.
        assertThat(DbType.REDSHIFT.directDriver()).isEqualTo(DbType.DirectDriver.RUNTIME);
        assertThat(JdbcDialectConfig.runtimeDriverJar(DbType.REDSHIFT)).isEqualTo("redshift-jdbc42.jar");
        assertThat(JdbcDialectConfig.hasDirectDriver(DbType.REDSHIFT)).isFalse();

        // Db2 도 배포처 공급이지만(IBM IPLA 라 번들하지 않는다) jcc 가 dialect-it 용으로 test scope 에 있어
        // 테스트 클래스패스에서는 열려 있다 — 여기서 "닫힌다" 를 단언할 수 없다.
        assertThat(DbType.DB2.directDriver()).isEqualTo(DbType.DirectDriver.RUNTIME);
        assertThat(JdbcDialectConfig.runtimeDriverJar(DbType.DB2)).isEqualTo("db2jcc4.jar");
        assertThat(JdbcDialectConfig.hasDirectDriver(DbType.DB2)).isTrue();

        assertThat(JdbcDialectConfig.hasDirectDriver(DbType.POSTGRESQL)).isTrue();
    }

    @Test
    @DisplayName("socket read 상한은 pgjdbc 만 초 단위로 올림하고 나머지는 ms 그대로 싣는다")
    void socketReadTimeoutUnitDiffersPerDriver() {
        HikariConfig postgres = JdbcDialectConfig.forConnection(server(DbType.POSTGRESQL).build(), 60_001);
        HikariConfig oracle = JdbcDialectConfig.forConnection(server(DbType.ORACLE).build(), 60_001);
        HikariConfig mysql = JdbcDialectConfig.forConnection(server(DbType.MYSQL).build(), 60_001);

        assertThat(postgres.getDataSourceProperties()).containsEntry("socketTimeout", "61");
        assertThat(oracle.getDataSourceProperties()).containsEntry("oracle.jdbc.ReadTimeout", "60001");
        assertThat(mysql.getDataSourceProperties()).containsEntry("socketTimeout", "60001");
    }

    @Test
    @DisplayName("연결 시도 상한은 드라이버마다 제 이름과 단위로 싣는다 — 틀리면 에러 없이 무시된다")
    void connectAttemptLimitUnitDiffersPerDriver() {
        assertThat(connectLimitOf(DbType.POSTGRESQL))
                .containsEntry("connectTimeout", "5").containsEntry("loginTimeout", "5");
        assertThat(connectLimitOf(DbType.MYSQL))
                .containsEntry("connectTimeout", "4500").containsEntry("autoReconnect", "false");
        assertThat(connectLimitOf(DbType.MSSQL)).containsEntry("loginTimeout", "5");
        assertThat(connectLimitOf(DbType.ORACLE)).containsEntry("oracle.net.CONNECT_TIMEOUT", "4500");
    }

    private static Properties connectLimitOf(DbType dbType) {
        HikariConfig config = new HikariConfig();
        JdbcDialectConfig.applyConnectTimeout(config, dbType, 4_500);
        return config.getDataSourceProperties();
    }

    @Test
    @DisplayName("상한을 0 으로 주면 socket read 속성을 걸지 않는다 — 진단 풀이 제 타임아웃만 쓰도록")
    void zeroTimeoutLeavesSocketPropertyUnset() {
        HikariConfig config = JdbcDialectConfig.forConnection(server(DbType.POSTGRESQL).build(), 0);

        assertThat(config.getDataSourceProperties()).doesNotContainKey("socketTimeout");
    }

    @Test
    @DisplayName("PostgreSQL 스키마는 search_path 에 public 을 남긴다 — public 함수가 계속 보이도록")
    void postgresSchemaKeepsPublicOnSearchPath() {
        HikariConfig config = JdbcDialectConfig.forConnection(
                server(DbType.POSTGRESQL).schemaName("erp").build(), 0);

        assertThat(config.getConnectionInitSql()).isEqualTo("SET search_path TO \"erp\", public");
    }

    @Test
    @DisplayName("init SQL 에 끼울 수 없는 스키마명은 풀을 만들기 전에 거부된다")
    void unsafeSchemaNameIsRejected() {
        DbSource conn = server(DbType.MYSQL).schemaName("erp; DROP TABLE t").build();

        assertThatThrownBy(() -> JdbcDialectConfig.forConnection(conn, 0))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("한글 스키마명으로도 풀이 열린다 — init SQL 에 싣는 방언은 따옴표 안이든 맨이름이든 그대로 싣는다")
    void koreanSchemaNameOpensAPool() {
        assertThat(JdbcDialectConfig.forConnection(server(DbType.POSTGRESQL).schemaName("영업").build(), 0)
                .getConnectionInitSql()).isEqualTo("SET search_path TO \"영업\", public");
        assertThat(JdbcDialectConfig.forConnection(server(DbType.MYSQL).schemaName("영업_2").build(), 0)
                .getConnectionInitSql()).isEqualTo("USE 영업_2");
        assertThatCode(() -> JdbcDialectConfig.forConnection(server(DbType.ORACLE).schemaName("영업").build(), 0))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("따옴표 안에 싣는 스키마명의 \" 는 겹쳐 써서 인용을 깨지 못한다")
    void quotedSchemaNameCannotBreakOutOfQuotes() {
        HikariConfig config = JdbcDialectConfig.forConnection(
                server(DbType.POSTGRESQL).schemaName("erp\"; DROP TABLE t; --").build(), 0);

        assertThat(config.getConnectionInitSql())
                .isEqualTo("SET search_path TO \"erp\"\"; DROP TABLE t; --\", public");
    }

    @Test
    @DisplayName("제어문자가 든 스키마명은 어느 방언이든 거부된다")
    void controlCharacterInSchemaNameIsRejected() {
        DbSource conn = server(DbType.MSSQL).schemaName("erp\n").build();

        assertThatThrownBy(() -> JdbcDialectConfig.forConnection(conn, 0))
                .isInstanceOf(BusinessException.class);
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "MYSQL", "MARIA", "MSSQL", "ORACLE", "TIBERO", "DB2",
            "REDSHIFT", "CLICKHOUSE", "CUBRID", "SYBASE", "SAP_IQ"})
    @DisplayName("DB 이름 칸으로 드라이버 속성을 URL 에 덧붙일 수 없다")
    void databaseNameCannotAppendDriverProperties(DbType dbType) {
        for (String databaseName : List.of("db?allowLoadLocalInfile=true&autoDeserialize=true",
                "db;socketFactoryClass=x", "db:securityMechanism=9;", "db\n")) {
            assertThatThrownBy(() -> JdbcDialectConfig.jdbcUrl(server(dbType).databaseName(databaseName).build()))
                    .as(databaseName).isInstanceOf(BusinessException.class);
        }
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "MYSQL", "MSSQL", "ORACLE", "DB2", "REDSHIFT",
            "CUBRID", "SAP_IQ", "SNOWFLAKE"})
    @DisplayName("host 칸에는 호스트명·IP 만 실린다 — 경로·속성을 덧붙이면 거부된다")
    void hostCannotCarryPathOrProperties(DbType dbType) {
        for (String host : List.of("evil:1/x?socketFactory=y#", "db.local/x", "db.local;databaseName=other", "db local")) {
            assertThatThrownBy(() -> JdbcDialectConfig.jdbcUrl(server(dbType).host(host).build()))
                    .as(host).isInstanceOf(BusinessException.class);
        }
    }

    @Test
    @DisplayName("정상적인 좌표는 그대로 실린다 — IP·IPv6·MSSQL named instance·공백 든 MSSQL DB 이름·한글 DB 이름")
    void ordinaryCoordinatesStillBuildUrls() {
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.POSTGRESQL).host("10.0.0.11").databaseName("영업_db").build()))
                .isEqualTo("jdbc:postgresql://10.0.0.11:1234/영업_db");
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.POSTGRESQL).host("[fe80::1%eth0]").build()))
                .isEqualTo("jdbc:postgresql://[fe80::1%eth0]:1234/sales");
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.MSSQL).host("db-01.corp\\SQLEXPRESS").databaseName("Sales DW").build()))
                .isEqualTo("jdbc:sqlserver://db-01.corp\\SQLEXPRESS:1234;databaseName=Sales DW");
        assertThat(JdbcDialectConfig.jdbcUrl(server(DbType.ORACLE).databaseName("orclpdb1.example.com").build()))
                .isEqualTo("jdbc:oracle:thin:@db.local:1234/orclpdb1.example.com");
    }

    @Test
    @DisplayName("Oracle SID 칸으로도 드라이버 속성을 덧붙일 수 없다")
    void oracleSidCannotAppendDriverProperties() {
        assertThatThrownBy(() -> JdbcDialectConfig.jdbcUrl(server(DbType.ORACLE).sid("ORCL?oracle.net.ssl=x").build()))
                .isInstanceOf(BusinessException.class);
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"DUCKDB", "SQLITE"})
    @DisplayName("파일 경로에 ? 를 붙여 read-only 등 드라이버 속성을 덮을 수 없다")
    void filePathCannotAppendDriverProperties(DbType dbType) {
        DbSource conn = DbSource.builder().id(1L).dbType(dbType).databaseName("/data/sales.db?open_mode=6").build();

        assertThatThrownBy(() -> JdbcDialectConfig.forConnection(conn, 0)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("파일형 DbSource 는 read-only 로만 열린다 — 쓰기 연결은 파일 락을 독점한다")
    void fileDatabaseOpensReadOnly() {
        DbSource conn = DbSource.builder().id(1L).dbType(DbType.DUCKDB)
                .databaseName("/data/sales.duckdb").build();

        HikariConfig config = JdbcDialectConfig.forConnection(conn, 60_000);

        assertThat(config.getJdbcUrl()).isEqualTo("jdbc:duckdb:/data/sales.duckdb");
        assertThat(config.isReadOnly()).isTrue();
        assertThat(config.getDataSourceProperties()).containsEntry("duckdb.read_only", "true");
    }

    @Test
    @DisplayName("Snowflake 는 host 슬롯의 account 로 주소를 만들고 database·schema 는 연결 속성으로 넘긴다")
    void snowflakeUsesAccountHostAndConnectionProperties() {
        HikariConfig config = JdbcDialectConfig.forConnection(
                server(DbType.SNOWFLAKE).host("orgname-acct").schemaName("CRYPTO_BITCOIN").build(), 0);

        assertThat(config.getJdbcUrl()).isEqualTo("jdbc:snowflake://orgname-acct.snowflakecomputing.com/");
        assertThat(config.getUsername()).isEqualTo("u");
        assertThat(config.getDataSourceProperties())
                .containsEntry("db", "sales")
                .containsEntry("schema", "CRYPTO_BITCOIN");
        assertThat(JdbcDialectConfig.jdbcUrl(
                server(DbType.SNOWFLAKE).host("xy12345.ap-northeast-2.aws.snowflakecomputing.com").build()))
                .isEqualTo("jdbc:snowflake://xy12345.ap-northeast-2.aws.snowflakecomputing.com/");
    }

    @Test
    @DisplayName("Snowflake 키 파일의 account·user·password 가 접속 좌표가 된다")
    void snowflakeKeyFileSuppliesAccountAndCredentials() {
        JdbcDialectConfig.SnowflakeKey key = JdbcDialectConfig.parseSnowflakeKey("spider2-snowflake.json",
                "{\"user\": \"DAQUV\", \"password\": \"secret\", \"account\": \"RSRSBDK-YDB67606\"}"
                        .getBytes(StandardCharsets.UTF_8));

        assertThat(key).isEqualTo(new JdbcDialectConfig.SnowflakeKey("RSRSBDK-YDB67606", "DAQUV", "secret"));
        assertThat(JdbcDialectConfig.snowflakeUrl(key.account()))
                .isEqualTo("jdbc:snowflake://RSRSBDK-YDB67606.snowflakecomputing.com/");
    }

    @Test
    @DisplayName("Snowflake 키 파일이 DB Source 키 폴더 밖이거나 값이 빠졌으면 풀을 만들기 전에 거부한다")
    void snowflakeKeyFileProblemsAreRejected(@TempDir Path dir) throws IOException {
        assertThatThrownBy(() -> JdbcDialectConfig.parseSnowflakeKey("partial.json",
                "{\"user\": \"DAQUV\", \"account\": \"acct\"}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("'password'");

        Path outside = Files.writeString(dir.resolve("outside.json"),
                "{\"user\": \"DAQUV\", \"password\": \"secret\", \"account\": \"acct\"}");
        assertThatThrownBy(() -> JdbcDialectConfig.forConnection(
                server(DbType.SNOWFLAKE).dbUserPw(outside.toString()).build(), 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB Source 키 폴더")
                .hasMessageNotContaining(dir.toString());
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    @DisplayName("직결 드라이버가 반입된 방언은 전부 설정이 조립된다 — 열거형과 분기가 갈리지 않게")
    void everyBundledDialectBuildsAConfig(DbType dbType) {
        DbSource conn = server(dbType).build();

        if (dbType.hasBundledDirectDriver()) {
            assertThatCode(() -> JdbcDialectConfig.forConnection(conn, 60_000)).doesNotThrowAnyException();
        } else if (dbType.directDriver() == DbType.DirectDriver.RUNTIME) {
            // 드라이버는 배포처가 넣는다 — 테스트 클래스패스에는 없어 풀 설정(드라이버 로드)까지는 못 간다.
            // 좌표는 드라이버 없이도 조립돼야 한다: jar 만 넣으면 붙는다는 말이 참이려면.
            assertThat(JdbcDialectConfig.jdbcUrl(conn)).startsWith("jdbc:");
        } else {
            assertThatThrownBy(() -> JdbcDialectConfig.jdbcUrl(conn)).isInstanceOf(BusinessException.class);
        }
    }
}
