package com.daquv.quvi.service.sql;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Pattern;

import org.postgresql.PGConnection;
import org.postgresql.core.Parser;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import oracle.jdbc.OracleConnection;

import com.fasterxml.jackson.databind.JsonNode;
import com.daquv.quvi.util.JsonMappers;

/**
 * 직결 session 을 실행 주체의 신원으로 바꿨다가 되돌리는 자리 — gateway 가 {@code userId} 로 하는 일을
 * quvi-data 의 JDBC 전송이 한다.
 *
 * <p>⛔ 전환에 실패하면 본문을 돌리지 말 것. 연결 계정으로 계속하면 켠 배포가 안 켠 배포보다 나쁘다 —
 * 운영자는 켰다고 믿고 실행은 켜기 전과 같다. ⛔ 되돌리지 못한 커넥션은 풀로 돌려보내지 말 것 —
 * 다음 요청이 남의 신원으로 나간다. 그래서 되돌림 실패는 {@link Connection#abort} 다.
 *
 * <p>방언마다 바꾸는 문장과 되돌리는 문장이 다르다 — 어느 방언이 어떻게 바꾸는지, 못 바꾸면 왜인지는
 * {@link #support} 한 곳에 default 없이 적는다. PostgreSQL 은 트랜잭션 스코프({@code SET LOCAL}) 라 되돌림이
 * rollback 이고, 나머지는 session 스코프라 {@code finally} 에서 명시적으로 되돌린다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JdbcSubjectSession {

    private final ExecuteAsSettingService settings;

    /** 신원이 바뀐 session 안에서 도는 본문. checked 예외 허용 — 호출자의 예외 변환을 그대로 둔다. */
    @FunctionalInterface
    public interface Body<R> {
        R run() throws Exception;
    }

    /**
     * 연결이 켜져 있으면 {@code userId} 의 롤로 session 을 바꾸고 {@code body} 를 돌린 뒤 되돌린다. 꺼져 있으면
     * 그대로 돌린다.
     *
     * @param userId 실행 주체 — 요청자든 담당자든 여기서는 구분하지 않는다. 켜진 연결에서 비어 있으면 거부
     */
    public <R> R run(Connection connection, DbSource dbConnection, String userId, Body<R> body)
            throws Exception {
        ExecuteAsSettingDto setting = settings.current(dbConnection.getId());
        if (!setting.isEnabled()) {
            return body.run();
        }
        String role = settings.roleNameFor(dbConnection, userId);
        DbType dbType = dbConnection.getDbType();
        String cannot = dbType == null ? "방언이 없습니다." : support(dbType);
        if (cannot != null) {
            // 켜기와 방언 수정 모두 저장 시점에 걸러지지만, 그 거름이 생기기 전에 방언을 바꾼 연결이 여기 올 수 있다.
            throw new ExecuteAsRefusedException(
                    "이 방언(" + dbType + ")에서는 실행 주체로 전환할 수 없어 실행하지 않았습니다 — " + cannot);
        }
        return switch (dbType) {
            case POSTGRESQL -> asPostgresRole(connection, role, body);
            case MSSQL -> asSqlServerUser(connection, role, body);
            case ORACLE -> asOracleProxyUser(connection, role, body);
            case MYSQL, MARIA -> asMySqlRole(connection, dbType, role, body);
            case SNOWFLAKE -> asSnowflakeRole(connection, role, body);
            case REDSHIFT -> asSessionAuthorization(connection, role, body);
            case DB2 -> asDb2SessionUser(connection, role, body);
            case SYBASE -> asSybaseProxy(connection, role, body);
            case SAP_IQ -> asIqSetUser(connection, role, body);
            case BIGQUERY, DATABRICKS, TIBERO, CLICKHOUSE, CUBRID, DUCKDB, SQLITE, SALESFORCE ->
                    throw new IllegalStateException("support() 와 어긋난 방언: " + dbType);
        };
    }

    /**
     * 연결이 켜져 있고, 쓰기에 transaction 을 끝내거나 session 신원을 바꿀 수 있는 문장이 있는가. 켜져 있을 때 전환은
     * 한 번이라 — PostgreSQL 은 COMMIT 이 전환을 거두고, 다른 방언의 되돌림·롤 전환 문장은 그 뒤 문장을 승인한 사람이 아닌
     * 신원으로 돌린다.
     */
    public boolean leavesSubject(DbSource dbConnection, List<String> statements) {
        if (!settings.current(dbConnection.getId()).isEnabled()) {
            return false;
        }
        String dialect = dbConnection.resolveDialect();
        return statements.stream().anyMatch(statement -> WriteBreakdown.controlsSession(statement, dialect));
    }

    /** {@link #leavesSubject} 인 쓰기를 거부한다. */
    public void refuseSessionControl(DbSource dbConnection, List<String> statements) {
        if (leavesSubject(dbConnection, statements)) {
            throw new ExecuteAsRefusedException(
                    "Execute as subject 가 켜져 있는데 쓰기에 transaction 을 끝내거나 session 신원을 바꿀 수 있는 문장이 있어 "
                            + "실행하지 않았습니다 — 그 문장 뒤는 승인한 사람이 아닌 신원으로 돌 수 있습니다. 그 문장을 빼고 다시 승인받으십시오.");
        }
    }

    /** 승인한 쓰기가 도는 동안 session 이 승인한 사람인지 본다. */
    public interface SubjectWatch {
        SubjectWatch NONE = new SubjectWatch() {
        };

        /** 문장을 보내기 전에 — DB 가 여러 문장으로 읽을 글이면 거부한다. */
        default void before(String sql) throws SQLException {
        }

        /** 문장이 돈 뒤, commit 전에 — 신원이 달라졌으면 던진다. 부른 쪽이 rollback 한다. */
        default void after() throws SQLException {
        }

        /**
         * commit 때로 미뤄 둔 트리거를 지금 돌리는 문장, 없으면 null. commit 안에서 돌면 {@link #after} 가 볼 수 없다 —
         * 부른 쪽이 마지막 문장 뒤에 이것을 돌리고 {@link #after} 를 한 번 더 부른다.
         */
        default String runsDeferred() {
            return null;
        }
    }

    /** 쓰기의 문장이 도는 동안 session 신원이 승인한 사람이 아니게 됐다 — 엔진의 거절이 아니라 quvi-data 가 rollback 한 것이다. */
    public static final class SubjectChanged extends SQLException {

        SubjectChanged(String message) {
            super(message);
        }
    }

    /**
     * {@link #run} 의 본문 안에서, 문장을 보내기 전에 부른다. 지금 신원이 실행 주체인지 확인하고, 문장마다 다시 확인할 자리를
     * 준다. 글로 거르는 것은 함수·트리거 안의 전환을 보지 못한다 — DB 에게 누구인지 묻는 것만이 그 결과를 안다.
     *
     * <p>PostgreSQL 만 본다. 다른 방언은 {@link #refuseSessionControl} 까지다.
     */
    public SubjectWatch keep(Connection connection, DbSource dbConnection, String userId) throws SQLException {
        if (dbConnection.getDbType() != DbType.POSTGRESQL || !settings.current(dbConnection.getId()).isEnabled()) {
            return SubjectWatch.NONE;
        }
        String role = settings.roleNameFor(dbConnection, userId);
        List<String> subject = postgresIdentity(connection);
        // 이름은 63 byte 에서 잘린다. SET ROLE "none" 은 롤이 아니라 전환을 거두는 말이라 여기서 걸린다.
        if (subject.get(0).isEmpty() || !role.startsWith(subject.get(0))) {
            throw new ExecuteAsRefusedException("실행 주체 '" + role + "' 로 전환했는데 DB 의 현재 롤은 '" + subject.get(0)
                    + "' 라 실행하지 않았습니다.");
        }
        boolean standardStrings = !"off".equals(
                connection.unwrap(PGConnection.class).getParameterStatus("standard_conforming_strings"));
        return new SubjectWatch() {
            @Override
            public void before(String sql) throws SQLException {
                // 드라이버가 가르는 대로 센다 — 토크나이저가 문자열로 읽은 조각을 DB 는 문장으로 돌릴 수 있다.
                if (Parser.parseJdbcSql(sql, standardStrings, false, true, false, false).size() > 1) {
                    throw new SubjectChanged("the database reads this statement as more than one");
                }
            }

            @Override
            public void after() throws SQLException {
                List<String> now = postgresIdentity(connection);
                if (!subject.equals(now)) {
                    throw new SubjectChanged("the session was no longer the person who approved the write");
                }
            }

            @Override
            public String runsDeferred() {
                return "SET CONSTRAINTS ALL IMMEDIATE";
            }
        };
    }

    // current_user·session_user 는 함수가 아니라 문법이라 search_path 로 가려지지 않는다.
    private static List<String> postgresIdentity(Connection connection) throws SQLException {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT current_user, session_user")) {
            rs.next();
            return List.of(rs.getString(1), rs.getString(2));
        }
    }

    /**
     * session 신원을 바꿀 수단이 없는 직결 transport(BigQuery·Salesforce)가 문장을 보내기 전에 부른다 — 연결이 켜져 있으면
     * 거부한다. 설정을 읽을 수 없어도 거부한다.
     */
    public void refuseIfEnabled(DbSource dbConnection) {
        if (!settings.current(dbConnection.getId()).isEnabled()) {
            return;
        }
        // 켜기와 DB Source 수정 모두 저장 시점에 걸러지지만, 그 거름이 생기기 전에 켠 연결이 여기 올 수 있다.
        DbTransport.Support transport = dbConnection.transport().support(DbTransport.Operation.SESSION_SUBJECT_SWITCH);
        throw new ExecuteAsRefusedException(
                "Execute as subject 가 켜져 있는데 실행 주체로 전환할 수 없어 실행하지 않았습니다 — " + transport.reason());
    }

    /**
     * 이 방언이 session 신원을 바꿀 수 있는가 — 바꿀 수 있으면 null, 없으면 화면에 그대로 싣는 이유.
     *
     * <p>default 를 두지 않는다 — 방언이 늘면 컴파일러가 이 칸을 요구한다. "아직 안 열었다" 를 "못 한다" 로
     * 적지 않는다: 불가는 그 DB 에 바꿀 수단이 없거나 quvi-data 가 그 DB 를 직결하지 않는 것뿐이다.
     */
    public static String support(DbType dbType) {
        return switch (dbType) {
            case POSTGRESQL, MSSQL, ORACLE, MYSQL, MARIA, SNOWFLAKE, REDSHIFT, DB2, SYBASE, SAP_IQ -> null;
            case BIGQUERY -> "BigQuery 에는 session 신원을 바꾸는 문장이 없습니다 — job 은 등록된 서비스 계정으로 돕니다.";
            case SALESFORCE -> "Salesforce 에는 session 신원을 바꾸는 수단이 없습니다 — 질의는 External Client App 에 정한 실행 사용자(Run As)로 돕니다.";
            case DATABRICKS -> "Databricks 는 위임(PROXY)으로만 붙습니다 — 실행 주체로 좁히는 일은 gateway 가 합니다.";
            case TIBERO -> "Tibero 의 session 신원 전환 수단(Oracle proxy 인증에 대응하는 것)을 아직 지원하지 않습니다.";
            case CLICKHOUSE -> "ClickHouse 는 요청마다 접속 계정으로 돌고, quvi 가 쓰는 판에 session 신원을 바꾸는 문장이 없습니다.";
            case CUBRID -> "CUBRID 에는 session 신원을 바꾸는 문장이 없습니다.";
            case DUCKDB, SQLITE -> "사용자 계정이 없는 내장 DB 라 바꿀 신원이 없습니다.";
        };
    }

    // SET LOCAL 은 트랜잭션 밖에서는 경고만 남기고 아무것도 안 한다 — 그래서 autoCommit 을 반드시 끈다.
    // 스트리밍 커서가 이미 껐으면 여기서 다시 안 건드리고, 켠 쪽이 되돌린다.
    private <R> R asPostgresRole(Connection connection, String role, Body<R> body) throws Exception {
        boolean prevAutoCommit = connection.getAutoCommit();
        if (prevAutoCommit) {
            connection.setAutoCommit(false);
        }
        boolean switched = false;
        try {
            execute(connection, "SET LOCAL ROLE " + quoteIdentifier(role), role);
            switched = true;
            return body.run();
        } finally {
            // 읽기 전용 — rollback 이 곧 되돌림이다. 실패하면 이 session 은 남의 신원을 든 채라 끊는다.
            boolean restored = rollbackQuietly(connection);
            if (restored && prevAutoCommit) {
                restored = setAutoCommitQuietly(connection, true);
            }
            if (!restored && switched) {
                abort(connection, role);
            }
        }
    }

    private <R> R asSqlServerUser(Connection connection, String role, Body<R> body) throws Exception {
        execute(connection, "EXECUTE AS USER = " + quoteLiteral(role), role);
        try {
            return body.run();
        } finally {
            try (Statement stmt = connection.createStatement()) {
                stmt.execute("REVERT");
            } catch (SQLException | RuntimeException e) {
                log.warn("[ExecuteAs] REVERT 실패 — session 을 끊는다: {}", e.toString());
                abort(connection, role);
            }
        }
    }

    private <R> R asOracleProxyUser(Connection connection, String role, Body<R> body) throws Exception {
        OracleConnection oracle;
        try {
            oracle = connection.unwrap(OracleConnection.class);
        } catch (SQLException e) {
            oracle = null;
        }
        if (oracle == null) {
            throw new ExecuteAsRefusedException(
                    "Oracle 드라이버 커넥션을 얻지 못해 실행 주체로 전환할 수 없습니다 — 실행하지 않았습니다.");
        }
        Properties props = new Properties();
        props.put(OracleConnection.PROXY_USER_NAME, role);
        try {
            oracle.openProxySession(OracleConnection.PROXYTYPE_USER_NAME, props);
        } catch (SQLException e) {
            throw refused(role, e);
        }
        try {
            return body.run();
        } finally {
            try {
                oracle.close(OracleConnection.PROXY_SESSION);
            } catch (SQLException | RuntimeException e) {
                log.warn("[ExecuteAs] proxy session 닫기 실패 — session 을 끊는다: {}", e.toString());
                abort(connection, role);
            }
        }
    }

    /**
     * MySQL·MariaDB 의 {@code SET ROLE} 은 활성 롤만 바꾸고 <b>계정에 직접 준 권한은 그대로 둔다</b> — 연결 계정이 데이터
     * 권한을 직접 들고 있으면 롤로 바꿔도 좁혀지지 않는다. 그래서 바꾸기 전에 연결 계정의 직접 권한을 보고, 있으면
     * 실행하지 않는다(켰다고 믿는데 좁혀지지 않는 것이 켜지 않은 것보다 나쁘다).
     */
    private <R> R asMySqlRole(Connection connection, DbType dbType, String role, Body<R> body) throws Exception {
        List<String> direct = directMySqlPrivileges(connection, role);
        if (!direct.isEmpty()) {
            throw new ExecuteAsRefusedException(
                    "연결 계정이 데이터 권한을 직접 들고 있어 롤 '" + role + "' 로 바꿔도 좁혀지지 않습니다 — 실행하지 않았습니다. "
                            + "연결 계정의 권한은 롤로만 주십시오: " + String.join(" / ", direct));
        }
        // MariaDB 에는 SET ROLE DEFAULT 가 없다 — 바꾸기 전의 활성 롤을 읽어 그것으로 되돌린다(없으면 NONE).
        String restore = "SET ROLE DEFAULT";
        if (dbType == DbType.MARIA) {
            String previous = singleValue(connection, "SELECT CURRENT_ROLE()", role);
            restore = previous == null ? "SET ROLE NONE" : "SET ROLE " + backtickIdentifier(previous);
        }
        execute(connection, "SET ROLE " + backtickIdentifier(role), role);
        try {
            return body.run();
        } finally {
            revert(connection, restore, role);
        }
    }

    private static String singleValue(Connection connection, String sql, String role) {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException e) {
            throw refused(role, e);
        }
    }

    /** MySQL·MariaDB 의 인용 식별자 — 안의 백틱은 두 번. 허용 문자 검사는 이미 지났다. */
    static String backtickIdentifier(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    /** 연결 계정에 직접 붙은 권한 줄 — USAGE 와 롤 부여 줄은 권한이 아니라 뺀다. */
    static List<String> directMySqlPrivileges(Connection connection, String role) {
        List<String> direct = new ArrayList<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SHOW GRANTS FOR CURRENT_USER()")) {
            while (rs.next()) {
                String line = rs.getString(1);
                if (grantsPrivilege(line)) {
                    direct.add(line);
                }
            }
        } catch (SQLException e) {
            throw refused(role, e);
        }
        return direct;
    }

    private static final Pattern GRANT_ON = Pattern.compile("^GRANT\\s+(.+?)\\s+ON\\s", Pattern.CASE_INSENSITIVE);

    static boolean grantsPrivilege(String line) {
        if (line == null) {
            return false;
        }
        var m = GRANT_ON.matcher(line.strip());
        // ON 이 없는 GRANT 는 롤 부여(GRANT `r` TO ...)다. USAGE 는 "아무 권한 없음" 이다.
        return m.find() && !m.group(1).strip().equalsIgnoreCase("USAGE");
    }

    /**
     * Snowflake 는 primary 롤 위에 secondary 롤의 권한을 더한다 — 새 계정은 기본이 ALL 이라 primary 만 바꾸면 연결
     * 계정의 다른 롤 권한이 그대로 남는다. 그래서 secondary 를 끄고 바꾸며, 되돌릴 때 둘 다 원래대로 돌린다.
     */
    private <R> R asSnowflakeRole(Connection connection, String role, Body<R> body) throws Exception {
        String previousRole;
        String previousSecondary;
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT CURRENT_ROLE(), CURRENT_SECONDARY_ROLES()")) {
            rs.next();
            previousRole = rs.getString(1);
            previousSecondary = rs.getString(2);
        } catch (SQLException e) {
            throw refused(role, e);
        }
        String restoreSecondary = snowflakeSecondaryRestore(previousSecondary);
        try {
            execute(connection, "USE SECONDARY ROLES NONE", role);
            execute(connection, "USE ROLE " + foldedIdentifier(role), role);
            return body.run();
        } finally {
            if (restoreSecondary == null || previousRole == null) {
                // 원래 상태를 읽지 못했다 — 추측으로 되돌리지 않고 커넥션을 버린다.
                abort(connection, role);
            } else {
                revert(connection, "USE ROLE " + quoteIdentifier(previousRole), role);
                revert(connection, restoreSecondary, role);
            }
        }
    }

    /** {@code CURRENT_SECONDARY_ROLES()} 의 JSON 을 되돌리는 문장으로. 읽지 못하면 null. */
    static String snowflakeSecondaryRestore(String json) {
        if (json == null) {
            return null;
        }
        try {
            JsonNode node = JsonMappers.DEFAULT.readTree(json);
            String value = node.path("value").asText("");
            String roles = node.path("roles").asText("");
            if ("ALL".equalsIgnoreCase(value) || "ALL".equalsIgnoreCase(roles)) {
                return "USE SECONDARY ROLES ALL";
            }
            if (roles.isBlank()) {
                return "USE SECONDARY ROLES NONE";
            }
            List<String> quoted = new ArrayList<>();
            for (String r : roles.split(",")) {
                if (!r.isBlank()) {
                    quoted.add(quoteIdentifier(r.strip()));
                }
            }
            return "USE SECONDARY ROLES " + String.join(", ", quoted);
        } catch (Exception e) {
            return null;
        }
    }

    /** Redshift — PostgreSQL 의 {@code SET ROLE} 이 없어 session 권한자 자체를 바꾼다(연결 계정이 superuser 여야 한다). */
    private <R> R asSessionAuthorization(Connection connection, String role, Body<R> body) throws Exception {
        execute(connection, "SET SESSION AUTHORIZATION " + quoteIdentifier(role), role);
        try {
            return body.run();
        } finally {
            revert(connection, "RESET SESSION AUTHORIZATION", role);
        }
    }

    /**
     * Db2 — {@code SET SESSION_USER} 는 작업 단위의 첫 문장이어야 한다. 커서를 위해 autoCommit 을 끈 커넥션이면 앞뒤로
     * 작업 단위를 닫는다(읽기 전용이라 rollback).
     */
    private <R> R asDb2SessionUser(Connection connection, String role, Body<R> body) throws Exception {
        endUnitOfWork(connection, role);
        execute(connection, "SET SESSION_USER = " + foldedIdentifier(role), role);
        try {
            return body.run();
        } finally {
            if (endUnitOfWorkQuietly(connection)) {
                revert(connection, "SET SESSION_USER = SYSTEM_USER", role);
            } else {
                abort(connection, role);
            }
        }
    }

    /** Sybase ASE — {@code set proxy} 로 바꾸고, 원래 login 으로 다시 {@code set proxy} 해 되돌린다. */
    private <R> R asSybaseProxy(Connection connection, String role, Body<R> body) throws Exception {
        String login = plainIdentifier(role);
        String original = singleValue(connection, "SELECT suser_name()", role);
        // 되돌림 문장은 바꾸기 전에 만든다 — 본문이 돈 뒤에야 못 쓰는 login 임을 알면 이미 주체의 신원으로 실행했고,
        // 그 예외가 되돌림도 abort 도 건너뛰어 바뀐 session 이 풀로 돌아간다.
        if (original == null || !PLAIN.matcher(original).matches()) {
            throw new ExecuteAsRefusedException(
                    "연결 계정의 login '" + original + "' 는 인용 없이 쓸 수 없는 이름이라 set proxy 로 되돌릴 수 없어 "
                            + "실행 주체로 전환하지 않았습니다 — 실행하지 않았습니다. 연결 계정은 영문·숫자·밑줄로 된 login 을 쓰십시오.");
        }
        String restore = "set proxy " + original;
        endUnitOfWork(connection, role);
        execute(connection, "set proxy " + login, role);
        try {
            return body.run();
        } finally {
            if (endUnitOfWorkQuietly(connection)) {
                revert(connection, restore, role);
            } else {
                abort(connection, role);
            }
        }
    }

    /** SAP IQ — {@code SETUSER} 로 바꾸고 인자 없는 {@code SETUSER} 로 되돌린다. */
    private <R> R asIqSetUser(Connection connection, String role, Body<R> body) throws Exception {
        execute(connection, "SETUSER " + quoteIdentifier(role), role);
        try {
            return body.run();
        } finally {
            revert(connection, "SETUSER", role);
        }
    }

    private static void revert(Connection connection, String sql, String role) {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(sql);
        } catch (SQLException | RuntimeException e) {
            log.warn("[ExecuteAs] '{}' 되돌리기 실패 — session 을 끊는다: {}", role, e.toString());
            abort(connection, role);
        }
    }

    private static void endUnitOfWork(Connection connection, String role) {
        if (!endUnitOfWorkQuietly(connection)) {
            throw new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED,
                    "실행 주체 '" + role + "' 로 바꾸기 전에 작업 단위를 닫지 못해 실행하지 않았습니다.");
        }
    }

    private static boolean endUnitOfWorkQuietly(Connection connection) {
        try {
            if (!connection.getAutoCommit()) {
                connection.rollback();
            }
            return true;
        } catch (SQLException | RuntimeException e) {
            log.warn("[ExecuteAs] 작업 단위 닫기 실패: {}", e.toString());
            return false;
        }
    }

    private static final Pattern PLAIN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    /** 인용 없이 쓰면 대문자로 접히는 방언(Snowflake·Db2) — 평범한 이름은 접히게 두고, 아니면 그대로 인용한다. */
    static String foldedIdentifier(String name) {
        return PLAIN.matcher(name).matches() ? name.toUpperCase(Locale.ROOT) : quoteIdentifier(name);
    }

    /** 인용 규칙이 서버 설정에 매인 자리(Sybase {@code set proxy}) — 평범한 이름만 받는다. */
    private static String plainIdentifier(String name) {
        if (name == null || !PLAIN.matcher(name).matches()) {
            throw new ExecuteAsRefusedException(
                    "'" + name + "' 는 이 DB 에서 인용 없이 쓸 수 있는 login 이름이 아니라 실행하지 않았습니다 — "
                            + "영문·숫자·밑줄로 된 이름을 쓰십시오.");
        }
        return name;
    }

    private static void execute(Connection connection, String sql, String role) {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(sql);
        } catch (SQLException e) {
            throw refused(role, e);
        }
    }

    private static ExecuteAsRefusedException refused(String role, SQLException e) {
        // DB 가 전환을 거부한 사유가 운영자가 GRANT 를 고칠 유일한 단서라 일반화하지 않는다.
        return new ExecuteAsRefusedException(
                "실행 주체 '" + role + "' 로 전환하지 못해 실행하지 않았습니다: " + e.getMessage(), e);
    }

    private static boolean rollbackQuietly(Connection connection) {
        try {
            connection.rollback();
            return true;
        } catch (SQLException | RuntimeException e) {
            log.warn("[ExecuteAs] rollback 실패: {}", e.toString());
            return false;
        }
    }

    private static boolean setAutoCommitQuietly(Connection connection, boolean value) {
        try {
            connection.setAutoCommit(value);
            return true;
        } catch (SQLException | RuntimeException e) {
            log.warn("[ExecuteAs] autoCommit 복구 실패: {}", e.toString());
            return false;
        }
    }

    // 풀(Hikari)의 프록시 커넥션은 abort 를 받으면 물리 커넥션을 닫고 풀에서 뺀다 — close 는 반납이라 안 된다.
    private static void abort(Connection connection, String role) {
        log.warn("[ExecuteAs] '{}' 신원을 되돌리지 못한 커넥션을 풀에서 뺀다", role);
        try {
            connection.abort(Runnable::run);
        } catch (SQLException | RuntimeException e) {
            log.error("[ExecuteAs] 커넥션 abort 실패 — 남의 신원을 든 커넥션이 풀에 남을 수 있다: {}", e.toString());
        }
    }

    /** 큰따옴표 식별자 — 안의 큰따옴표는 두 번. 허용 문자 검사는 이미 지났다. */
    static String quoteIdentifier(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    /** 작은따옴표 리터럴 — 안의 작은따옴표는 두 번. */
    static String quoteLiteral(String value) {
        return "'" + value.replace("'", "''") + "'";
    }
}
