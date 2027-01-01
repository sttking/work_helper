package com.daquv.quvi.service.sql.write;

import java.sql.SQLException;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.SqlExecutor;

import cubrid.jdbc.driver.CUBRIDException;

/**
 * 승인된 쓰기를 엔진이 거절한 갈래 — 판정을 고칠 재료라 Audit Log 가 남긴다. SQLState 의 class 로 가르고 그 방언의 벤더 코드로
 * 보탠다.
 */
public enum WriteErrorKind {
    PERMISSION_DENIED,
    SYNTAX,
    /** 엔진이 아니라 quvi-data 가 거절했다 — 바꾼 행이 DB Source 의 결과 행 상한을 넘었다. */
    ROW_CAP,
    /** 엔진이 아니라 quvi-data 가 되돌렸다 — 문장이 session 을 승인한 사람이 아니게 했다. */
    SUBJECT_CHANGED,
    /** quvi-data 가 거절했다 — 남을 행이 그 사람이 볼 수 있는 행의 밖이다. */
    ROW_RULE,
    OTHER;

    // 권한 없음을 넓은 SQLState(42000·S0001·HY000)나 빈 SQLState 로 내는 벤더 — 코드로만 가른다. 같은 번호가 벤더마다 다른
    // 뜻이라(ClickHouse 497 은 권한, SQL Server 497 은 문법) 방언별로 둔다. 부호는 드라이버가 주는 그대로다.
    private static final Map<DbType, Set<Integer>> PERMISSION_CODES = new EnumMap<>(Map.ofEntries(
            // ORA-01031 권한 부족, ORA-01950 테이블스페이스 권한 없음, ORA-41900 객체 권한 없음
            Map.entry(DbType.ORACLE, Set.of(1031, 1950, 41900)),
            // TBR-17004 권한 없음, 17021 시스템 권한 부족, 8053 DML 권한 부족, 7175 GRANT 할 권한 없음 — JDBC 의 부호를 확인하지
            // 못해 둘 다 둔다.
            Map.entry(DbType.TIBERO, Set.of(17004, -17004, 17021, -17021, 8053, -8053, 7175, -7175)),
            // 1142 표, 1143 열, 1044 DB, 1227 특권, 1370 루틴, 1211·1410 사용자 만들기
            Map.entry(DbType.MYSQL, Set.of(1142, 1143, 1044, 1227, 1370, 1211, 1410)),
            Map.entry(DbType.MARIA, Set.of(1142, 1143, 1044, 1227, 1370, 1211, 1410)),
            // 229 객체, 230 열, 262 문장, 297·300 서버 권한, 916 DB 접근
            Map.entry(DbType.MSSQL, Set.of(229, 230, 262, 297, 300, 916)),
            // 229 객체, 230 열, 262 문장, 10330·10331 객체·문장(15.x+), 10302 DBO·SA 만
            Map.entry(DbType.SYBASE, Set.of(229, 230, 262, 10330, 10331, 10302)),
            // SQLCODE -121 권한 없음 — jConnect 로 붙으면 Sybase 번호 262 로 온다
            Map.entry(DbType.SAP_IQ, Set.of(-121, 262)),
            // SQLCODE -551 객체 권한, -552 작업 권한, -556 회수할 수 없는 권한
            Map.entry(DbType.DB2, Set.of(-551, -552, -556)),
            // 003001 권한 부족, 003102·003103 GRANT·REVOKE 권한 부족
            Map.entry(DbType.SNOWFLAKE, Set.of(3001, 3102, 3103)),
            // ACCESS_DENIED, DATABASE_ACCESS_DENIED, READONLY(읽기 전용 계정), QUERY_IS_PROHIBITED(정의를 막은 계정)
            Map.entry(DbType.CLICKHOUSE, Set.of(497, 291, 164, 392))));

    // CUBRID 는 SQLState 를 비우고 엔진 코드(음수)만 준다 — SAP IQ 가 같은 음수를 다른 뜻으로 쓰므로 드라이버나 방언으로 먼저 가른다.
    // ER_AU_DBA_ONLY, NO_GRANT_OPTION, *_FAILURE(-156~-163), NOT_OWNER, OWNER_ONLY_GRANT_PRIVILEGE
    private static final Set<Integer> CUBRID_PERMISSION_CODES =
            Set.of(-140, -147, -156, -157, -158, -159, -160, -161, -162, -163, -167, -1365);
    // -493 문법, -494 의미 검사(없는 표·열). DML 의 권한 거절도 의미 검사가 잡아 -494 로 오므로 서버 언어(en_US·ko_KR)의 문구로만
    // 갈린다.
    private static final Set<Integer> CUBRID_SYNTAX_CODES = Set.of(-493, -494);
    private static final List<String> CUBRID_AUTHORIZATION_WORDS = List.of(
            "is not authorized on", "authorization failure", "권한이 없습니다", "권한 부여 실패");

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** @param dbType 거절한 DB Source 의 방언 — null 이면 SQLState 로만 가른다 */
    public static WriteErrorKind of(Throwable error, DbType dbType) {
        if (error instanceof SqlExecutor.RowsChangedOverCap) {
            return ROW_CAP;
        }
        if (error instanceof JdbcSubjectSession.SubjectChanged) {
            return SUBJECT_CHANGED;
        }
        if (error instanceof SqlExecutor.RowOutsideRule) {
            return ROW_RULE;
        }
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof CUBRIDException cubrid) {
                return ofCubrid(cubrid.getErrorCode(), cubrid.getMessage());
            }
            if (t instanceof SQLException sql) {
                return of(dbType, sql.getSQLState(), sql.getErrorCode(), sql.getMessage());
            }
        }
        return OTHER;
    }

    static WriteErrorKind of(DbType dbType, String sqlState, int vendorCode, String message) {
        if (dbType == DbType.CUBRID) {
            return ofCubrid(vendorCode, message);
        }
        String state = sqlState == null ? "" : sqlState.toUpperCase(Locale.ROOT);
        if ("42501".equals(state) || "42502".equals(state) || state.startsWith("28")
                || PERMISSION_CODES.getOrDefault(dbType, Set.of()).contains(vendorCode)
                || (message != null && message.toLowerCase(Locale.ROOT).contains("insufficient privilege"))) {
            return PERMISSION_DENIED;
        }
        if (state.startsWith("42") || state.startsWith("S0")) {
            return SYNTAX;
        }
        return OTHER;
    }

    static WriteErrorKind ofCubrid(int engineCode, String message) {
        String text = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (CUBRID_PERMISSION_CODES.contains(engineCode)
                || CUBRID_AUTHORIZATION_WORDS.stream().anyMatch(text::contains)) {
            return PERMISSION_DENIED;
        }
        return CUBRID_SYNTAX_CODES.contains(engineCode) ? SYNTAX : OTHER;
    }
}
