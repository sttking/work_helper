package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.zaxxer.hikari.HikariConfig;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 직결(JDBC) 풀의 방언별 접속 설정 — URL·드라이버·드라이버 속성·스키마.
 *
 * <p>풀을 여는 곳은 여럿이어도(조회 풀·진단 풀·야자 execute 격리 풀) 방언 지식은 여기 한 벌이다.
 * 호출부는 돌려받은 설정에 <b>풀 파라미터만</b> 얹는다 — 방언 분기를 호출부에 다시 쓰면 새 방언이
 * 한쪽 풀에서만 붙는다.
 *
 * <p>계약 — {@code switch} 는 {@code default} 를 두지 않는다. 새 {@link DbType} 이 추가되면 여기서
 * 컴파일이 깨져야 한다: 조용히 기본값으로 떨어지면 그 방언만 timeout 없이 돈다.
 */
@Slf4j
public final class JdbcDialectConfig {

    private JdbcDialectConfig() {}

    /**
     * 배포처가 공급하는 드라이버({@link DbType.DirectDriver#RUNTIME})의 로드 결과. 클래스패스는 기동 시
     * 정해지므로 프로세스 수명 동안 답이 바뀌지 않는다 — jar 를 넣었으면 재기동해야 한다.
     */
    private static final Map<DbType, Boolean> RUNTIME_DRIVER_PRESENT = new ConcurrentHashMap<>();

    private static final Pattern BARE_SCHEMA_NAME = Pattern.compile("[\\p{L}\\p{N}_]+");

    // 호스트명·IPv4, MSSQL 의 named instance(host\instance), 대괄호 IPv6.
    private static final Pattern URL_HOST = Pattern.compile(
            "[\\p{L}\\p{N}._\\\\-]+|\\[[0-9A-Fa-f:.]+(%[\\p{Alnum}._-]+)?]");

    // 풀은 정적 조립이라 설정을 주입받을 자리가 없다 — 기동 시 DbSourceTlsConfig 가 한 번 싣는다.
    private static volatile boolean trustServerCertificate;

    /** 기동 시 {@code DbSourceTlsConfig} 만 부른다. 이미 열린 풀에는 닿지 않는다. */
    public static void configureTrustServerCertificate(boolean trust) {
        trustServerCertificate = trust;
    }

    /**
     * 이 dialect 로 직결할 드라이버가 <b>이 인스턴스에</b> 있는지 — 직결 도달 판정의 단일 판정원
     * ({@code DbSource.isReachable()}·설정 화면의 DB 종류 목록이 이것을 본다).
     *
     * <p>{@link DbType.DirectDriver#RUNTIME} 은 드라이버 클래스를 <b>초기화 없이</b> 찾아본다. 초기화까지
     * 돌리면 드라이버 정적 초기화의 부작용(DriverManager 등록)이 판정 호출에서 일어난다.
     */
    public static boolean hasDirectDriver(DbType dbType) {
        return switch (dbType.directDriver()) {
            case BUNDLED -> true;
            case NONE, SDK -> false;
            case RUNTIME -> RUNTIME_DRIVER_PRESENT.computeIfAbsent(dbType, JdbcDialectConfig::isDriverLoadable);
        };
    }

    /** 배포처가 드라이버 폴더에 넣어야 할 jar 이름. {@link DbType.DirectDriver#RUNTIME} 이 아니면 {@code null}. */
    public static String runtimeDriverJar(DbType dbType) {
        return switch (dbType) {
            case SYBASE, SAP_IQ -> "jconn42.jar";
            case TIBERO -> "tibero6-jdbc.jar";
            case DB2 -> "db2jcc4.jar";
            case REDSHIFT -> "redshift-jdbc42.jar";
            case POSTGRESQL, MSSQL, ORACLE, MYSQL, BIGQUERY, MARIA, SNOWFLAKE, DATABRICKS,
                 CLICKHOUSE, DUCKDB, CUBRID, SQLITE, SALESFORCE -> null;
        };
    }

    private static boolean isDriverLoadable(DbType dbType) {
        String driverClass = driverClassName(dbType);
        try {
            Class.forName(driverClass, false, JdbcDialectConfig.class.getClassLoader());
            log.info("🔌 {} 직결 드라이버 확인: {}", dbType, driverClass);
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            log.info("🔌 {} 직결 드라이버 없음: {} — 클래스패스에 없어 직결이 닫힌다", dbType, driverClass);
            return false;
        }
    }

    /**
     * @param socketReadTimeoutMs read 하나가 블로킹될 수 있는 상한. 0 이하면 걸지 않는다. 쿼리 하나의
     *                            상한이 아니므로 호출부의 statement 상한보다 길어야 한다 — 짧으면 정상적으로
     *                            오래 도는 쿼리가 여기서 먼저 끊긴다.
     */
    public static HikariConfig forConnection(DbSource conn, long socketReadTimeoutMs) {
        return forConnection(conn, null, socketReadTimeoutMs);
    }

    /**
     * @param target host 칸이 이중화 후보 목록일 때 붙을 후보. {@code null} 이면 지금 살아 있다고 판단한 첫 후보로 붙고, 이중화가
     *               아니면 host·port 칸 그대로다.
     */
    public static HikariConfig forConnection(DbSource conn, DbSourceEndpoints.Target target, long socketReadTimeoutMs) {
        DbType dbType = conn.getDbType();
        DbSourceEndpoints.Target chosen = target != null ? target : DbSourceEndpoints.preferred(conn);
        HikariConfig config = new HikariConfig();
        if (usesSnowflakeKeyFile(conn)) {
            SnowflakeKey key = readSnowflakeKey(conn.getDbUserPw().trim());
            config.setJdbcUrl(snowflakeUrl(key.account()));
            config.setUsername(key.user());
            config.setPassword(key.password());
        } else {
            config.setJdbcUrl(chosen == null ? jdbcUrl(conn) : jdbcUrl(conn, chosen.host(), chosen.port()));
            config.setUsername(conn.getDbUserId());
            config.setPassword(conn.getDbUserPw());
        }
        config.setDriverClassName(driverClassName(dbType));
        applySocketReadTimeout(config, dbType, socketReadTimeoutMs);
        applyTransportSecurity(config, dbType, trustServerCertificate);
        applyClickHouseDriverProperties(config, conn);
        applyMysqlTypeProperties(config, dbType);
        applyFileDbProperties(config, conn);
        applySnowflakeDatabase(config, conn);
        applySchema(config, conn);
        return config;
    }

    /**
     * Snowflake 의 password 슬롯이 {@code .json} 으로 끝나면 그 파일의 {@code account}·{@code user}·
     * {@code password} 로 붙는다 — host·Username 슬롯은 읽지 않는다. 비밀 값이 quvi DB 와 편집 화면을
     * 거치지 않게 하려는 것이고, BigQuery 가 같은 슬롯에 서비스 계정 키 경로를 싣는 것과 같은 규칙이다.
     */
    static boolean usesSnowflakeKeyFile(DbSource conn) {
        String pw = conn.getDbUserPw();
        return conn.getDbType() == DbType.SNOWFLAKE && pw != null && pw.trim().endsWith(".json");
    }

    record SnowflakeKey(String account, String user, String password) {}

    // 파일 형식은 Spider 2.0 벤치마크의 snowflake_credential.json 과 같다. 풀을 만들 때 한 번 읽으므로
    // 파일을 바꿨으면(PAT 만료 교체 등) 연결을 저장해 풀을 evict 하거나 재기동해야 새 값으로 붙는다.
    static SnowflakeKey readSnowflakeKey(String path) {
        return parseSnowflakeKey(path, DbSourceKeyFiles.read(path));
    }

    static SnowflakeKey parseSnowflakeKey(String path, byte[] content) {
        JsonNode node;
        try {
            node = JsonMappers.DEFAULT.readTree(content);
        } catch (IOException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Snowflake 키 파일이 JSON 이 아닙니다: " + path);
        }
        return new SnowflakeKey(requiredText(node, "account", path), requiredText(node, "user", path),
                requiredText(node, "password", path));
    }

    private static String requiredText(JsonNode node, String field, String path) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Snowflake 키 파일에 '" + field + "' 값이 없습니다: " + path);
        }
        return value.asText().trim();
    }

    /**
     * account 식별자({@code orgname-account} 또는 {@code locator.region})를 받는다. 전체 호스트명을 넣어도
     * 그대로 쓴다. 포트는 읽지 않는다 — 드라이버가 HTTPS 443 으로 붙는다.
     */
    static String snowflakeUrl(String account) {
        String host = account == null ? "" : account.trim();
        if (!host.toLowerCase(Locale.ROOT).endsWith(".snowflakecomputing.com")) {
            host = host + ".snowflakecomputing.com";
        }
        return "jdbc:snowflake://" + host + "/";
    }

    // Snowflake 의 information_schema 는 현재 database 안만 보여준다 — database 가 비면 스키마 조회가
    // "no current database" 로 실패한다. URL 이 아니라 연결 속성으로 넘겨 이름을 URL 인코딩하지 않는다.
    private static void applySnowflakeDatabase(HikariConfig config, DbSource conn) {
        String databaseName = conn.getDatabaseName();
        if (conn.getDbType() != DbType.SNOWFLAKE || databaseName == null || databaseName.isBlank()) {
            return;
        }
        config.addDataSourceProperty("db", databaseName.trim());
    }

    /** 연결이 살아 있는지 묻는 가장 싼 질의. */
    public static String probeQuery(DbType dbType) {
        return "SELECT 1" + scalarFromClause(dbType);
    }

    /** 테이블 없는 SELECT 뒤에 붙일 FROM 절 — 필요 없으면 빈 문자열. 앞에 공백이 붙어 있다. */
    public static String scalarFromClause(DbType dbType) {
        // Oracle 계열·Db2 는 FROM 없는 SELECT 를 받지 않는다.
        if (dbType == DbType.DB2) {
            return " FROM SYSIBM.SYSDUMMY1";
        }
        return dbType == DbType.ORACLE || dbType == DbType.TIBERO ? " FROM DUAL" : "";
    }

    static String jdbcUrl(DbSource conn) {
        return jdbcUrl(conn, conn.getHost(), conn.getPort());
    }

    private static String jdbcUrl(DbSource conn, String host, Integer port) {
        String databaseName = conn.getDatabaseName();
        DbType dbType = conn.getDbType();
        requireUrlSafeCoordinates(dbType, host, databaseName, conn.getSid());
        return switch (dbType) {
            case POSTGRESQL -> String.format("jdbc:postgresql://%s:%d/%s", host, port, databaseName);
            case MYSQL, MARIA -> String.format("jdbc:mysql://%s:%d/%s", host, port, databaseName);
            case MSSQL -> String.format(
                    "jdbc:sqlserver://%s:%d;databaseName=%s", host, port, databaseName);
            case ORACLE -> {
                // SID 가 지정되면 SID 형태(:sid), 아니면 Service Name 형태(/service).
                String sid = conn.getSid();
                yield sid != null && !sid.isBlank()
                        ? String.format("jdbc:oracle:thin:@%s:%d:%s", host, port, sid.trim())
                        : String.format("jdbc:oracle:thin:@%s:%d/%s", host, port, databaseName);
            }
            // Tibero 는 SID/Service Name 구분이 없다 — DB 이름 하나이고 콜론 형태만 받는다.
            // 드라이버 jar 없이 넣은 미실측 값이다(아래 드라이버 클래스명도) — 첫 실접속 때 확인할 것.
            case TIBERO -> String.format("jdbc:tibero:thin:@%s:%d:%s", host, port, databaseName);
            // DB2·REDSHIFT 도 드라이버 jar 없이 넣은 미실측 값이다 — 첫 실접속 때 확인할 것.
            case DB2 -> String.format("jdbc:db2://%s:%d/%s", host, port, databaseName);
            case REDSHIFT -> String.format("jdbc:redshift://%s:%d/%s", host, port, databaseName);
            // 포트는 HTTP 인터페이스(기본 8123)다 — native TCP 9000 을 넣으면 붙지 않는다.
            case CLICKHOUSE -> String.format("jdbc:clickhouse://%s:%d/%s", host, port, databaseName);
            // `//host:port/db` 가 아니라 콜론으로 이어 붙이는 형태다
            // (jdbc:CUBRID:host:port:db:user:password:[?prop]). 계정 두 칸을 비워 Hikari 가 넘기는
            // 자격증명을 쓴다 — URL 에 박으면 비밀번호가 풀 이름·로그에 그대로 실린다. 마지막
            // 콜론은 속성 구분자 자리라 속성이 없어도 있어야 한다.
            case CUBRID -> String.format("jdbc:CUBRID:%s:%d:%s:::", host, port, databaseName);
            // 파일 경로 하나가 좌표 전부다. 경로는 database 이름 슬롯에 실린다.
            case DUCKDB -> "jdbc:duckdb:" + databaseName;
            case SQLITE -> "jdbc:sqlite:" + databaseName;
            // jConnect 형식. 드라이버는 같아도 DB 를 고르는 자리가 다르다 — ASE 는 경로(`/db`), IQ 는
            // ServiceName 속성이다(서버 하나에 DB 가 여럿일 때). 배포처(IQ 16.1) DBeaver 가 IQ 형식으로
            // 붙는다. 비어 있으면 서버 기본 DB 로 붙도록 그 자리를 아예 뺀다.
            case SYBASE -> databaseName == null || databaseName.isBlank()
                    ? String.format("jdbc:sybase:Tds:%s:%d", host, port)
                    : String.format("jdbc:sybase:Tds:%s:%d/%s", host, port, databaseName);
            case SAP_IQ -> databaseName == null || databaseName.isBlank()
                    ? String.format("jdbc:sybase:Tds:%s:%d", host, port)
                    : String.format("jdbc:sybase:Tds:%s:%d?ServiceName=%s", host, port, databaseName);
            // host 슬롯에 account 식별자를 싣는다. database·schema 는 연결 속성으로 간다.
            case SNOWFLAKE -> snowflakeUrl(host);
            case BIGQUERY -> throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "BigQuery 는 JDBC 로 붙지 않습니다. BigQueryService 를 사용하세요.");
            case SALESFORCE -> throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Salesforce 는 JDBC 로 붙지 않습니다. SalesforceService 를 사용하세요.");
            case DATABRICKS -> throw unreachableDialect(dbType);
        };
    }

    // host·DB 이름·SID 는 URL 에 그대로 이어 붙는다. 드라이버는 ?·;·&·= 뒤를 연결 속성으로 읽으므로
    // 거르지 않으면 이 칸들이 socketFactory·역직렬화 같은 드라이버 속성을 켜는 자리가 된다.
    // 공백은 막지 않는다 — 속성을 열지 못하고, MSSQL 은 공백 든 DB 이름이 정상이다.
    private static void requireUrlSafeCoordinates(DbType dbType, String host, String databaseName, String sid) {
        switch (dbType) {
            // SQLite 드라이버는 경로의 ? 뒤를 속성으로 읽는다(open_mode 를 덮으면 read-only 가 풀린다).
            case DUCKDB, SQLITE -> requireNoUrlDelimiter(databaseName, "?", "파일 경로");
            // database 는 URL 이 아니라 연결 속성으로 간다.
            case SNOWFLAKE -> requireUrlHost(host);
            // CUBRID 는 콜론이 DB 이름 뒤의 계정 칸을 가른다.
            case CUBRID -> {
                requireUrlHost(host);
                requireNoUrlDelimiter(databaseName, "?;&=:", "데이터베이스 이름");
            }
            case ORACLE -> {
                requireUrlHost(host);
                requireNoUrlDelimiter(databaseName, "?;&=", "데이터베이스 이름");
                requireNoUrlDelimiter(sid == null ? null : sid.trim(), "?;&=", "SID");
            }
            case POSTGRESQL, MYSQL, MARIA, MSSQL, TIBERO, DB2, REDSHIFT, CLICKHOUSE, SYBASE, SAP_IQ -> {
                requireUrlHost(host);
                requireNoUrlDelimiter(databaseName, "?;&=", "데이터베이스 이름");
            }
            // URL 을 만들지 않는다 — 아래 switch 가 이유를 적어 거부한다.
            case BIGQUERY, DATABRICKS, SALESFORCE -> { }
        }
    }

    // 비어 있으면 묻지 않는다 — 빈 칸이 URL 에 실리는 것은 이 검사 전과 같다.
    private static void requireUrlHost(String host) {
        if (host != null && !host.isEmpty() && !URL_HOST.matcher(host).matches()) {
            throw invalidCoordinate("호스트", host);
        }
    }

    private static void requireNoUrlDelimiter(String value, String delimiters, String slot) {
        if (value != null && value.chars().anyMatch(c -> Character.isISOControl(c) || delimiters.indexOf(c) >= 0)) {
            throw invalidCoordinate(slot, value);
        }
    }

    private static BusinessException invalidCoordinate(String slot, String value) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "연결 주소에 넣을 수 없는 문자가 든 " + slot + ": " + value.replaceAll("\\p{Cntrl}", "?"));
    }

    private static String driverClassName(DbType dbType) {
        return switch (dbType) {
            case POSTGRESQL -> "org.postgresql.Driver";
            case MYSQL, MARIA -> "com.mysql.cj.jdbc.Driver";
            case MSSQL -> "com.microsoft.sqlserver.jdbc.SQLServerDriver";
            case ORACLE -> "oracle.jdbc.OracleDriver";
            case TIBERO -> "com.tmax.tibero.jdbc.TbDriver";
            case DB2 -> "com.ibm.db2.jcc.DB2Driver";
            case REDSHIFT -> "com.amazon.redshift.Driver";
            case CLICKHOUSE -> "com.clickhouse.jdbc.ClickHouseDriver";
            case CUBRID -> "cubrid.jdbc.driver.CUBRIDDriver";
            case DUCKDB -> "org.duckdb.DuckDBDriver";
            case SQLITE -> "org.sqlite.JDBC";
            // 배포처가 공급한다(jconn42.jar) — 배포물에 없다. 배포처 DBeaver 가 쓰는 클래스와 같다.
            case SYBASE, SAP_IQ -> "com.sybase.jdbc42.jdbc.SybDriver";
            // 4.x 의 위치다. 옛 net.snowflake.client.jdbc.SnowflakeDriver 는 이것을 상속한 호환용 껍데기다.
            case SNOWFLAKE -> "net.snowflake.client.api.driver.SnowflakeDriver";
            case BIGQUERY, DATABRICKS, SALESFORCE -> throw unreachableDialect(dbType);
        };
    }

    /**
     * 도달 불가 dialect 로 직결 좌표를 조립하려 할 때의 실패. 등록 시점 게이트
     * ({@code DbSource.isReachable()})가 이미 거부하므로 여기 오는 것은 게이트보다 먼저 저장된
     * 옛 행뿐이다 — 그래서 조용히 넘기지 않고 이유를 적어 터뜨린다.
     */
    private static BusinessException unreachableDialect(DbType dbType) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "직접 연결(JDBC) 드라이버가 없는 DB 종류입니다: " + dbType
                + ". 이 연결의 연결 방식을 프록시 위임(PROXY)로 바꾸세요.");
    }

    /**
     * 드라이버 socket read 상한 — 응답이 오지 않는 소켓에서 스레드를 회수하는 <b>마지막 겹</b>.
     * {@code setQueryTimeout} 과 {@code cancel()} 은 서버 응답을 전제하고 fetch 라운드트립에는 걸리지도
     * 않아서, 서버가 TCP 블랙홀이 되거나 첫 {@code next()} 에서 멈추면 이 겹만 남는다.
     */
    private static void applySocketReadTimeout(HikariConfig config, DbType dbType, long millis) {
        if (millis <= 0) {
            return;
        }
        switch (dbType) {
            // pgjdbc 만 단위가 초다.
            case POSTGRESQL -> config.addDataSourceProperty("socketTimeout",
                    String.valueOf(Math.max(1L, (millis + 999L) / 1000L)));
            case MYSQL, MARIA, MSSQL -> config.addDataSourceProperty("socketTimeout", String.valueOf(millis));
            case ORACLE -> config.addDataSourceProperty("oracle.jdbc.ReadTimeout", String.valueOf(millis));
            // 드라이버가 HTTP 로 붙으므로 이름이 socket_timeout 이다. JDBC 표준 속성이 아니라 클라이언트
            // 옵션이라, 다른 방언 이름으로는 안 걸리고 조용히 무제한이 된다.
            case CLICKHOUSE -> config.addDataSourceProperty("socket_timeout", String.valueOf(millis));
            // 걸 자리가 없다 — CUBRID 드라이버는 socket read 상한을 속성으로 내놓지 않고 queryTimeout(초)
            // 만 받는데, 그건 앞의 setQueryTimeout 겹과 같은 것이라 겹이 늘지 않는다. 즉 이 방언은
            // <b>마지막 겹이 없다</b>: 브로커가 TCP 블랙홀이 되면 watchdog 의 cancel() 까지 무력하고
            // 스레드는 풀로 돌아오지 않는다. 속성이 생기면 여기 붙인다(빠뜨린 것이 아니라 없는 것이다).
            case CUBRID -> { }
            // 임베디드 — 소켓이 없어 걸 자리가 없다.
            case DUCKDB, SQLITE -> { }
            // 드라이버 속성명을 실측하지 못했다. 틀린 이름은 에러 없이 무시되므로 추측으로 채우지 않는다.
            case TIBERO, SYBASE, SAP_IQ, SNOWFLAKE, DB2, REDSHIFT ->
                    log.warn("🔌 socket read timeout 미지원 dbType={} — 무제한 fetch 위험", dbType);
            case BIGQUERY, DATABRICKS, SALESFORCE -> { }
        }
    }

    /**
     * 드라이버의 연결 시도 하나의 상한. Hikari 의 connectionTimeout 만으로는 모자란다 — 풀을 닫을 때 진행 중인 시도를
     * 기다리는데, pgjdbc 는 Hikari 가 주는 login timeout 을 읽지 않아 연결을 받아 놓고 답하지 않는 상대를 끝없이 기다린다.
     */
    static void applyConnectTimeout(HikariConfig config, DbType dbType, long millis) {
        String seconds = String.valueOf(Math.max(1L, (millis + 999L) / 1000L));
        switch (dbType) {
            case POSTGRESQL -> {
                config.addDataSourceProperty("connectTimeout", seconds);
                config.addDataSourceProperty("loginTimeout", seconds);
            }
            case MYSQL, MARIA -> {
                config.addDataSourceProperty("connectTimeout", String.valueOf(millis));
                // 스키마를 지정한 연결은 autoReconnect 를 켠다 — 드라이버가 다시 시도하느라 상한을 넘기고 거절된 까닭을 잃는다.
                config.addDataSourceProperty("autoReconnect", "false");
            }
            case MSSQL -> config.addDataSourceProperty("loginTimeout", seconds);
            case ORACLE -> config.addDataSourceProperty("oracle.net.CONNECT_TIMEOUT", String.valueOf(millis));
            // 속성 이름을 실측하지 못했다. 틀린 이름은 에러 없이 무시되므로 추측으로 채우지 않는다.
            case TIBERO, SYBASE, SAP_IQ, SNOWFLAKE, DB2, REDSHIFT, CLICKHOUSE, CUBRID -> { }
            case DUCKDB, SQLITE, BIGQUERY, DATABRICKS, SALESFORCE -> { }
        }
    }

    /**
     * 연결 구간 TLS. MSSQL 은 암호화하고 서버 인증서를 JVM trust list 로 검증한다 — 검증을 넘기는 것은 배포가
     * 켜는 opt-in 뿐이다. 다른 방언은 드라이버 기본값을 그대로 둔다(MySQL·MariaDB·PostgreSQL 은 서버가 TLS 를 내주면
     * 암호화). 함정: 끄는 값을 박으면 TLS 를 요구하는 고객 DB 에 붙을 길이 없고, 자격증명과 결과 행이 평문으로 간다.
     */
    static void applyTransportSecurity(HikariConfig config, DbType dbType, boolean trustServerCertificate) {
        if (dbType != DbType.MSSQL) {
            return;
        }
        config.addDataSourceProperty("encrypt", "true");
        config.addDataSourceProperty("trustServerCertificate", String.valueOf(trustServerCertificate));
    }

    /**
     * ClickHouse 드라이버가 <b>배포물에 없는 라이브러리를 기본값으로 고르는</b> 두 자리를 돌려놓는다.
     *
     * <p><b>응답 압축</b>: 기본 알고리즘이 LZ4 인데 lz4-java 는 드라이버 pom 에서 {@code provided} 라
     * 따라오지 않는다 — 서버가 압축해 보내는 순간 첫 응답 해제에서 "LZ4 is not supported" 로 죽고,
     * 그 실패가 JDBC 층에서 "bad SQL grammar [SELECT 1]" 로 둔갑해 나온다(2026-09-08 실측). gzip 은
     * {@code java.util.zip} 으로 풀려 반입이 필요 없다. 압축 자체를 끄지 않는 이유는 분석 질의의
     * 결과가 크고 그 비용을 네트워크에서 먼저 물기 때문이다. LZ4 가 필요할 만큼 차이가 나면 그때
     * lz4-java 를 반입하고 이 줄을 지우면 된다.
     *
     * <p>함정 — <b>Writes 를 켠 DB Source 는 압축하지 않는다</b>: DDL·INSERT 의 응답은 빈 본문인데 드라이버는 헤더를 보지
     * 않고 gzip 으로 풀어, 서버가 이미 실행한 문장을 "Input is not in the .gz format" 으로 실패시킨다.
     *
     * <p><b>HTTP 구현</b>: 기본값이 APACHE_HTTP_CLIENT 인데 httpclient5 를 반입하지 않아 <b>커넥션마다</b>
     * NoClassDefFoundError 를 던지고 URL connection 으로 내려앉는다. 결과는 같으니 내려앉을 자리를
     * 처음부터 고른다 — 안 그러면 정상 연결마다 스택트레이스가 로그에 쌓인다.
     */
    private static void applyClickHouseDriverProperties(HikariConfig config, DbSource conn) {
        if (conn.getDbType() != DbType.CLICKHOUSE) {
            return;
        }
        if (Boolean.TRUE.equals(conn.getWritesEnabled())) {
            config.addDataSourceProperty("compress", "false");
        } else {
            config.addDataSourceProperty("compress_algorithm", "gzip");
        }
        config.addDataSourceProperty("http_connection_provider", "HTTP_URL_CONNECTION");
    }

    /**
     * 파일을 직접 여는 DbSource 의 드라이버 속성. read-only 를 <b>강제</b>한다(설정으로 열지 않는다).
     *
     * <p><b>read-only</b> — quvi-data 는 인스턴스가 여럿인 배포를 전제하는데 DuckDB 는 <b>쓰기 연결이 파일
     * 락을 독점</b>해서, 한 인스턴스가 write 로 열면 다른 인스턴스는 물론 같은 인스턴스의 다른 풀도
     * read 조차 못 붙는다(실측: write 로 잡힌 파일에 read-only 로 붙으면 "Conflicting lock is held").
     * read-only 끼리는 프로세스가 달라도 공존한다 — 즉 read-only 는 편의가 아니라 <b>이중화의 전제</b>다.
     * 고객 DB Source 는 읽기 전용이라는 domain 전제와도 일치한다. SQLite 는 쓰기 연결이 읽기를 막지는 않지만,
     * 쓰기 모드로 열면 경로 오타가 빈 DB 파일을 새로 만든다.
     *
     * <p><b>결과 스트리밍</b>(DuckDB) — 이 속성이 없으면 DuckDB 는 첫 행을 주기 전에 결과 <b>전체를 native 로
     * materialize</b> 한다(실측: 3M 행에서 첫 행까지 565ms → 49ms). 상한 자체는 읽기 루프가 지켜
     * 결과가 틀리지는 않지만, 상한 위쪽 행까지 만들어 놓고 버리는 셈이라 큰 테이블 한 번이 프로세스
     * 메모리를 밀어올린다. {@code setFetchSize} 로는 안 걸리고 이 연결 속성이라야 커서가 돈다.
     *
     * <p>존재하지 않는 경로를 read-only 로 열면 드라이버가 즉시 실패한다(빈 DB 를 만들지 않는다) —
     * 오타 난 경로가 "테이블 0개인 정상 연결" 로 보이지 않게 해주는 성질이라 그대로 둔다.
     */
    private static void applyFileDbProperties(HikariConfig config, DbSource conn) {
        if (!conn.usesFilePathCoordinate()) {
            return;
        }
        // switch 식이어야 한다 — 문(statement)인 enum switch 는 상수를 빠뜨려도 컴파일된다.
        Map<String, String> fileDbProperties = switch (conn.getDbType()) {
            case DUCKDB -> Map.of(
                    "duckdb.read_only", "true",
                    "jdbc_stream_results", "true",
                    // agent SQL 이 도는 연결이다 — read-only 는 DB 파일 쓰기만 막고 read_text·read_csv·httpfs 로
                    // 컨테이너의 파일·내부망을 읽는 것은 막지 않는다. 한 번 끄면 문장이 다시 켜지 못한다.
                    "enable_external_access", "false");
            // SQLITE_OPEN_READONLY 하나만 — CREATE 비트가 없어야 없는 경로가 빈 DB 로 생기지 않는다.
            // 결과는 드라이버가 이미 한 행씩 꺼내므로 스트리밍 속성이 따로 없다.
            case SQLITE -> Map.of("open_mode", "1");
            // 위의 usesFilePathCoordinate() 가 거르므로 닿지 않는다.
            case POSTGRESQL, MSSQL, ORACLE, MYSQL, BIGQUERY, DB2, MARIA, REDSHIFT, SNOWFLAKE,
                 DATABRICKS, SYBASE, SAP_IQ, TIBERO, CLICKHOUSE, CUBRID, SALESFORCE ->
                    throw new IllegalStateException("파일 DB 속성이 없는 dbType: " + conn.getDbType());
        };
        fileDbProperties.forEach(config::addDataSourceProperty);
        config.setReadOnly(true);
    }

    /**
     * MySQL·MariaDB 의 {@code TINYINT(1)} 을 선언대로 정수로 읽는다 — 스키마 유무와 상관없이 모든 연결에.
     *
     * <p>Connector/J 기본값({@code tinyInt1isBit=true})은 {@code TINYINT(1)} 을 BIT 로 보고하고 값을 Boolean
     * 으로 준다. 0~3 이 든 코드 칼럼이 false/true/true/true 로 접혀 GROUP BY 가 코드를 합치고 Code Mapping 이
     * 이름을 못 붙이는데 에러는 없다. 스키마 조회(information_schema)는 이미 tinyint 로 읽는다.
     * 함정: 이 줄을 지우거나 스키마 갈래로 옮기면 그 연결만 조용히 다시 Boolean 이 된다.
     */
    private static void applyMysqlTypeProperties(HikariConfig config, DbType dbType) {
        if (dbType != DbType.MYSQL && dbType != DbType.MARIA) {
            return;
        }
        config.addDataSourceProperty("tinyInt1isBit", "false");
    }

    /**
     * MySQL·MariaDB 연결 속성. 스키마와 무관한 속성이지만 <b>스키마를 지정한 연결에만</b> 걸린다 — 스키마 없는 연결은 지금도 이 속성 없이 풀이 만들어지고,
     * 그 조건을 바꾸는 것은 동작 결정이라 {@link #applySchema} 의 이 방언 갈래에서만 부른다.
     */
    private static void applyMysqlDriverProperties(HikariConfig config) {
        config.addDataSourceProperty("characterEncoding", "utf8");
        config.addDataSourceProperty("autoReconnect", "true");
    }

    /**
     * 연결이 DB Source 의 schema 를 session 기본 schema 로 걸지 못하는 방언 — schema 가 소유자(owner)이고 session 의
     * 기본 소유자를 바꾸는 문장이 없다. 접속 계정이 아닌 소유자의 테이블은 SQL 이 {@code owner.table} 로 한정해야 닿는다.
     *
     * <p>함정: 승인한 쓰기는 이 값으로 한정 여부를 정한다. 한 방언을 false 로 돌리려면 {@link #applySchema} 에 그 방언의
     * session 기본 schema 를 실제로 거는 갈래가 먼저 서야 한다 — 아니면 쓰기가 접속 계정의 schema 에서 돈다.
     */
    public static boolean qualifiesSchemaInSql(DbType dbType) {
        return switch (dbType) {
            case ORACLE, TIBERO, CUBRID, SYBASE, SAP_IQ, MSSQL -> true;
            case POSTGRESQL, REDSHIFT, DB2, MYSQL, MARIA, DUCKDB, SQLITE, CLICKHOUSE, SNOWFLAKE, BIGQUERY,
                    DATABRICKS, SALESFORCE -> false;
        };
    }

    private static void applySchema(HikariConfig config, DbSource conn) {
        String schemaName = conn.getSchemaName();
        if (schemaName == null || schemaName.isBlank()) {
            return;
        }
        // 문자 종류는 여기서 묻지 않는다 — 영문만 받으면 한글 스키마는 풀을 열기도 전에 거절된다.
        // init SQL 에 끼우는 방언만 아래에서 제 방식대로 막는다(따옴표 안이면 escape, 맨이름이면 글자 검사).
        if (schemaName.chars().anyMatch(Character::isISOControl)) {
            throw invalidSchema(schemaName);
        }
        DbType dbType = conn.getDbType();
        if (qualifiesSchemaInSql(dbType)) {
            // Oracle·Tibero 는 URL(서비스명·DB 이름)이 인스턴스를 정하고, CUBRID(11.2+ user schema)·Sybase·SAP IQ 는
            // 접속이 이미 그 계정으로 붙는다 — 어느 쪽도 걸 문장이 없다. SQL Server 는 기본 schema 가 DB 사용자에 묶여
            // session 에서 바꿀 수 없고, Microsoft JDBC 드라이버에도 그 연결 속성이 없다(모르는 속성은 에러 없이 무시한다).
            log.info("🔌 {} 스키마 설정: {} (SQL 이 owner.table 로 한정한다)", dbType, schemaName);
            return;
        }
        switch (dbType) {
            // search_path 를 [지정 스키마, public] 으로 조립한다. pgjdbc 의 setSchema() 는 search_path 를
            // 지정 스키마 하나로 통째 대체해 public.DECRYPT() 등 public 함수를 못 찾게 만든다
            // (2026-07 serpcms 사례). 지정 스키마를 1순위로 두되 public 을 유지해 함수 접근을 보존한다.
            case POSTGRESQL, REDSHIFT -> config.setConnectionInitSql(
                    "SET search_path TO " + doubleQuoted(schemaName) + ", public");
            // jcc 의 연결 속성 이름(currentSchema)이다. 문서 기준이고 실측 전이다 — 틀린 이름은 에러 없이 무시된다.
            case DB2 -> config.addDataSourceProperty("currentSchema", schemaName);
            case MYSQL, MARIA -> {
                applyMysqlDriverProperties(config);
                config.setConnectionInitSql("USE " + bareName(schemaName));
            }
            case DUCKDB -> config.setConnectionInitSql("USE " + doubleQuoted(schemaName));
            // 파일 하나가 DB 하나라 바꿀 기본 스키마가 없다({@code main} 하나). ATTACH 한 DB 는 SQL 조립 쪽이 한정한다.
            case SQLITE -> { }
            // ClickHouse 는 층이 database 하나뿐이라 스키마 = database 다. HTTP 라 서버 session 이 없는데도
            // init SQL 이 먹는 이유는, 드라이버가 USE 를 서버로 보내지 않고 커넥션의 current database 로
            // 잡아 이후 질의에 실어 주기 때문이다. 인용부호를 붙이면 드라이버 파서가 이름의 일부로 읽는다.
            case CLICKHOUSE -> config.setConnectionInitSql("USE " + bareName(schemaName));
            // Snowflake 는 드라이버가 연결 속성 schema 로 session 기본 스키마를 잡는다.
            case SNOWFLAKE -> config.addDataSourceProperty("schema", schemaName);
            case BIGQUERY, DATABRICKS, SALESFORCE -> { }
        }
        log.info("🔌 {} 스키마 설정: {}", dbType, schemaName);
    }

    private static String doubleQuoted(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    // 인용 없이 init SQL 에 싣는 자리 — 글자·숫자·_ 만 받아 공백·; 로 문장을 잇지 못하게 한다.
    // \p{L} 이라 한글은 통과한다.
    private static String bareName(String name) {
        if (!BARE_SCHEMA_NAME.matcher(name).matches()) {
            throw invalidSchema(name);
        }
        return name;
    }

    private static BusinessException invalidSchema(String name) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "유효하지 않은 스키마명: " + name.replaceAll("\\p{Cntrl}", "?"));
    }
}
