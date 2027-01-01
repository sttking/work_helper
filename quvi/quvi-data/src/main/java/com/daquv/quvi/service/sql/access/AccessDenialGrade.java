package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.SemanticSqlGateway;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 셰이핑 거부와 열 권한이 걸린 실행 오류를 응답 등급으로 가른다 — 실행 표면(질의 agent·콘솔 agent·SQL 편집기·저장 문장 다시
 * 읽기·Data Endpoint)이 같은 판정과
 * 같은 문구를 쓴다. 표면마다 갈리면 같은 위반이 한쪽에선 정책 응답, 한쪽에선 도구 실패로 읽힌다.
 */
public final class AccessDenialGrade {

    /** 열람 컬럼 제한·table 거부 — 그 참조를 빼면 풀리는 정책 응답. */
    public static final String ACCESS_COLUMN_DENIED = "access_column_denied";
    /** mandatory 규칙을 걸지 못했다 — agent 가 할 수 있는 것이 없다(운영자 몫). */
    public static final String ACCESS_REJECTED = "access_rejected";

    private static final int WORDING = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS;

    /**
     * 방언별 "그런 컬럼 없음" 문구. quvi-data 가 투영 목록을 모르는 배포(placeholder 형)에서는 이 문구가
     * 열람 컬럼 위반의 <b>유일한</b> 신호라 여기서 알아보지 못하면 되돌릴 등급이 없다 — 못 알아본
     * 방언은 도구 실패로 남아 같은 위반이 배포마다 달리 보인다. db_type 을 더하면 그 방언의 문구를 여기와
     * {@code AccessDenialGradeDialectWordingTest} 에 함께 더한다(빠지면 그 테스트가 깨진다). Tibero 는 아직
     * 없다 — 실접속 전이라 이름이 실리는 문구를 확인하지 못했다.
     */
    // UNICODE_CHARACTER_CLASS — 없으면 \\w 가 ASCII 라 한글 컬럼명이 든 문구를 못 알아본다.
    private static final List<Pattern> UNKNOWN_COLUMN_PATTERNS = List.of(
            // PostgreSQL · Redshift
            Pattern.compile("column\\s+[\"']?([\\w.$#]+)[\"']?\\s+does not exist", WORDING),
            // H2(Column "A.X" not found) · DuckDB(Referenced column "x" not found in FROM clause) · SAP IQ(Column 'x' not found)
            Pattern.compile("column\\s+[\"'`]?([\\w.$#]+)[\"'`]?\\s+not found", WORDING),
            // DuckDB — 한정 참조
            Pattern.compile("does not have a column named\\s+\"([^\"]+)\"", WORDING),
            // MySQL · MariaDB
            Pattern.compile("unknown column\\s+['\"`]?([\\w.$#]+)['\"`]?", WORDING),
            // SQL Server · Sybase ASE
            Pattern.compile("invalid column name\\s+['\"`]?([\\w.$#]+)['\"`]?", WORDING),
            // Oracle — 한정 참조는 조각마다 따옴표로 보고된다("E"."SALARYX"). 컬럼은 마지막 조각이다.
            Pattern.compile("ORA-00904:\\s*(?:\"[^\"]+\"\\.)*\"([^\"]+)\""),
            Pattern.compile("ORA-00904:\\s*[\"']?([\\w.$#]+)[\"']?", Pattern.UNICODE_CHARACTER_CLASS),
            // Snowflake — 'A.X' 또는 따옴표 식별자 '"a"."x"'. 컬럼은 마지막 조각이다.
            Pattern.compile("invalid identifier\\s+'(?:\"?[^'\".]+\"?\\.)*\"?([^'\".]+)\"?'", WORDING),
            // BigQuery — 한정 참조는 "Name x not found inside a"
            Pattern.compile("Unrecognized name:\\s*`?([\\w$]+)`?", WORDING),
            Pattern.compile("Name\\s+`?([\\w$]+)`?\\s+not found inside\\b", WORDING),
            // Db2 — jcc 기본 문구는 SQLERRMC 에, 서버 문구를 받는 설정이면 SQL0206N 본문에 이름이 있다
            Pattern.compile("SQLCODE=-206,\\s*SQLSTATE=42703,\\s*SQLERRMC=([^,\\s]+)"),
            Pattern.compile("\"([^\"]+)\" is not valid in the context where it is used", WORDING),
            // Databricks — 한정 참조는 조각마다 backtick 이다(`a`.`x`). 컬럼은 마지막 조각이다. 아래는 Spark 3.2 이전 문구.
            Pattern.compile("with name\\s+(?:`[^`]+`\\.)*`([^`]+)`\\s+cannot be resolved", WORDING),
            Pattern.compile("cannot resolve\\s+'`?([\\w.$#]+)`?'\\s+given input columns", WORDING),
            // ClickHouse — 새 analyzer(이름 없는 참조 · 한정 참조), 옛 analyzer 순
            Pattern.compile("Unknown expression (?:or function )?identifier\\s+[`']([^`']+)[`']", WORDING),
            Pattern.compile("Identifier\\s+[`']([^`']+)[`']\\s+cannot be resolved", WORDING),
            Pattern.compile("Missing columns:\\s*'([^']+)'", WORDING),
            // SQLite
            Pattern.compile("no such column:\\s*([\\w.$#]+)", WORDING),
            // CUBRID — "Semantic: before ' from t'\nx is not defined." 이름은 줄이 바뀐 뒤에 온다.
            Pattern.compile("Semantic:[\\s\\S]*?([\\w.$#]+) is not defined\\.", WORDING),
            // Salesforce(SOQL) — INVALID_FIELD. 관계 경로는 "No such column 'X' on entity 'Account'" 로 마지막 조각만 싣는다.
            Pattern.compile("No such column\\s+'([\\w.$#]+)'\\s+on entity", WORDING));

    // 서버·로그인 언어가 영어가 아니면 위 문구가 오지 않는다 — 언어와 무관한 코드로 알아보고 이름만 문구에서 꺼낸다.
    // 42703 PostgreSQL·Redshift·Db2, 42S22 MySQL·MariaDB·X/Open
    private static final Set<String> UNKNOWN_COLUMN_STATES = Set.of("42703", "42S22");
    // SQL Server·Sybase ASE·SAP IQ(jConnect) 의 "그런 컬럼 없음". 드라이버로 먼저 가른다 — ClickHouse 의 207 은 모호한 이름이다.
    private static final int TDS_UNKNOWN_COLUMN = 207;
    private static final List<String> TDS_DRIVER_PACKAGES = List.of("com.microsoft.sqlserver.", "com.sybase.");

    // 언어마다 따옴표가 다르다(PostgreSQL 은 독일어 »x«, 프랑스어 « x »).
    private static final Pattern QUOTED_NAME =
            Pattern.compile("[\"'`«»“”„]\\s*([^\"'`«»“”„]+?)\\s*[\"'`«»“”„]", WORDING);
    // PostgreSQL 은 한정 참조를 따옴표 없이 싣는다(a.x). 일본어 문구는 이름에 조사를 붙여 쓴다.
    private static final Pattern QUALIFIED_NAME =
            Pattern.compile("[\\w$#]+\\.(?:[\\w$#]+\\.)*([\\w$#]+?)(?=は存在しません|[^\\w.$#]|$)", WORDING);

    private AccessDenialGrade() {
    }

    /**
     * 셰이핑 거부({@code accessRejected})의 등급. table 거부는 열 권한 거부와 <b>같은 등급</b>이다 — 도구 실패가 아니라
     * 정책 응답이라야 읽는 쪽이 원인 layer 를 짚는다.
     */
    public static String of(SemanticSqlGateway.Executable executable) {
        return grade(executable.accessTableDenied(), executable.deniedColumns());
    }

    public static String of(AccessShaping shaping) {
        return grade(shaping.tableDenied(), shaping.deniedColumns());
    }

    private static String grade(boolean tableDenied, List<String> deniedColumns) {
        return tableDenied || !deniedColumns.isEmpty() ? ACCESS_COLUMN_DENIED : ACCESS_REJECTED;
    }

    /** 이번 셰이핑이 <b>투영 목록</b>을 채운 테이블들 — 비면 열 권한과 무관한 실행이다. */
    public static ColumnRuleTables columnRuleTables(SemanticSqlGateway.Executable executable) {
        if (executable == null || !executable.accessApplied()) {
            return ColumnRuleTables.NONE;
        }
        List<String> unknownList = new ArrayList<>();
        Map<String, Map<String, String>> hiddenByTable = new LinkedHashMap<>();
        for (AccessShaper.AppliedRule rule : executable.accessRules()) {
            if (!"column".equalsIgnoreCase(rule.type())) {
                continue;
            }
            String label = rule.semanticTable() == null ? rule.table()
                    : rule.table() == null || rule.table().equalsIgnoreCase(rule.semanticTable()) ? rule.semanticTable()
                    : rule.semanticTable() + " (" + rule.table() + ")";
            if (label == null) {
                continue;
            }
            AccessShaper.KnownColumnList known = executable.knownColumnLists().stream()
                    .filter(list -> rule.equals(list.rule()))
                    .findFirst().orElse(null);
            if (known == null) {
                if (!unknownList.contains(label)) {
                    unknownList.add(label);
                }
            } else {
                hiddenByTable.computeIfAbsent(label, k -> new LinkedHashMap<>()).putAll(known.hiddenReferences());
            }
        }
        return new ColumnRuleTables(unknownList, hiddenByTable);
    }

    /**
     * 열 권한이 걸린 실행이 "그런 컬럼 없음" 으로 죽었으면 그 판정, 아니면 {@code null}(원래대로 전파).
     *
     * <p>목록을 모르는 테이블이 있으면 오타와 제한 컬럼을 가르지 못한다 — 채워질 목록이 filler 몫이라 대조할 대상이 없어
     * 원인을 단정하지 않는 문구로 말한다. 목록을 아는 테이블은 DB 가 보고한 이름이 그 테이블의 가려진 이름일 때만 원인으로 짚는다 —
     * 실행 전 판정이 소속을 못 정해 DB 로 보낸 참조가 여기 온다. 어느 쪽도 아니면 오타라 DB 의 실패 그대로 둔다.
     */
    public static ColumnDenied fromDbError(ColumnRuleTables columnRuleTables,
            List<SqlAnalysisService.AppliedRewrite> appliedRewrites, Throwable error) {
        if (columnRuleTables.isEmpty()) {
            return null;
        }
        UnknownColumn unknown = unknownColumn(error);
        if (unknown == null) {
            return null;
        }
        if (unknown.name() == null) {
            // 이름 없이는 아는 목록과 대조할 수 없다 — 목록을 모르는 테이블만 원인일 수 있다고 말한다.
            return columnRuleTables.unknownList().isEmpty() ? null : new ColumnDenied(
                    "'" + String.join(", ", columnRuleTables.unknownList()) + "' 에 열람 컬럼 제한이 걸려 있습니다. "
                            + "참조한 컬럼 중 열람 권한 밖이거나 존재하지 않는 컬럼이 있습니다 — 그 컬럼 없이 다시 시도하거나 "
                            + "사용자에게 확인하세요.", List.of(), null, unknown.dbMessage());
        }
        String bare = unknown.name().substring(unknown.name().lastIndexOf('.') + 1);
        List<String> tables = columnRuleTables.refusing(bare);
        if (tables.isEmpty()) {
            return null;
        }
        // 목록을 모르는 테이블이 함께 걸렸으면 그 이름이 어느 테이블의 것인지 모른다 — 아는 테이블의 표기를 붙이면 소속을 단정한다.
        List<String> columns = columnRuleTables.unknownList().isEmpty() ? columnRuleTables.references(bare) : List.of();
        if (columns.isEmpty()) {
            columns = List.of(reportedColumn(unknown.name(), appliedRewrites));
        }
        String message = "'" + String.join(", ", tables) + "' 에 열람 컬럼 제한이 걸려 "
                + "있습니다. 참조한 컬럼 '" + String.join(", ", columns) + "' 은 열람 권한 밖이거나 존재하지 않는 "
                + "컬럼입니다 — 그 컬럼 없이 다시 시도하거나 사용자에게 확인하세요.";
        return new ColumnDenied(message, columns, unknown.name(), unknown.dbMessage());
    }

    /**
     * 실행 실패 대신 던질 것 — {@link #fromDbError} 의 권한 거부, 아니면 {@link #withoutRowValues} 의 원문 없는 거부, 둘 다
     * 아니면 {@code null}(원래 실패를 그대로 던진다). 예외로 거부를 내는 표면(SQL 편집기·저장 문장 다시 읽기·보고서 실행 경로)이 쓴다.
     */
    public static RuntimeException refusalFromDbError(SemanticSqlGateway.Executable executable,
            List<SqlAnalysisService.AppliedRewrite> appliedRewrites, Throwable error) {
        ColumnDenied denied = fromDbError(columnRuleTables(executable), appliedRewrites, error);
        if (denied != null) {
            return new AccessRefusalException(ACCESS_COLUMN_DENIED, denied.detail(), error);
        }
        return withoutRowValues(executable, error);
    }

    /**
     * 행을 거르는 규칙이 들어간 문장을 DB 가 거부했으면 원문 대신 SQLState·오류 코드만 실은 같은 종류의 거부, 아니면 {@code null}.
     * 원문은 cause 로 남는다 — 사람·바깥 agent 에게 내는 자리는 이것의 메시지만 싣는다.
     */
    public static BusinessException withoutRowValues(SemanticSqlGateway.Executable executable, Throwable error) {
        return executable == null ? null
                : withoutRowValues(executable.accessApplied(), executable.accessRules(), error);
    }

    /** 여러 DB Source 로 나뉜 문장의 {@link #withoutRowValues(SemanticSqlGateway.Executable, Throwable)} — 규칙은 조각들의 것을 모은 것이다. */
    public static BusinessException withoutRowValues(boolean accessApplied, List<AccessShaper.AppliedRule> accessRules,
            Throwable error) {
        if (!filtersRows(accessApplied, accessRules)) {
            return null;
        }
        return withoutDbText(error, "행을 거르는 Access Rule 이 걸린 실행이라 DB 오류 원문은 싣지 않습니다 — 원문에 권한 밖 행의 "
                + "값이 실릴 수 있습니다.");
    }

    /**
     * 보는 사람에게 Masking 이 걸린 컬럼을 짚은 문장의 {@link #withoutRowValues} — 결과 행을 가려도 형변환 오류 원문은 원본 값을
     * 싣는다. 문장이 그 컬럼을 짚었는지는 호출자가 가린다. DB 의 문장 거부가 아니거나 문장만 되풀이하는 오류면 {@code null}.
     */
    public static BusinessException withoutMaskedValues(Throwable error) {
        return withoutDbText(error, "Masking 이 걸린 컬럼을 짚은 문장이라 DB 오류 원문은 싣지 않습니다 — 원문에 가려야 할 값이 "
                + "실릴 수 있습니다.");
    }

    private static BusinessException withoutDbText(Throwable error, String reason) {
        // DB 는 사람이 쓴 조건을 규칙의 조건보다 먼저 평가할 수 있다(권한 테이블을 subquery 로 읽는 규칙이면 PostgreSQL 이 그렇게
        // 한다) — 그러면 형변환 오류 원문에 권한 밖 행의 값이 실린다. 문법·이름 오류(SQLState 42)는 문장 조각만 되풀이하고, 그
        // 문장은 요청자가 SQL 편집기에서 셰이핑본으로 볼 수 있는 것이라 둔다. SQLState 를 모르면(DB Proxy·BigQuery·SQL Server 의
        // S0001) 값이 실렸는지 가를 수 없어 뺀다.
        ExceptionMessage kind = null;
        SQLException sqlError = null;
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (kind == null && t instanceof BusinessException be
                    && be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED) {
                kind = ExceptionMessage.PROXY_QUERY_FAILED;
            } else if (kind == null && t instanceof StatementRefusedException && t.getCause() != null) {
                kind = ExceptionMessage.SQL_EXECUTION_FAILED;
            }
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        if (kind == null) {
            return null;
        }
        String sqlState = sqlError == null ? null : sqlError.getSQLState();
        // Oracle 의 숫자 변환 실패(ORA-01722)는 42000 으로 오지만 23ai 부터 원문에 그 값을 싣는다.
        if (sqlState != null && sqlState.startsWith("42") && sqlError.getErrorCode() != 1722) {
            return null;
        }
        String message = "DB 가 이 SQL 을 거부했습니다" + codes(sqlState, sqlError) + ". " + reason
                + " 형변환·나눗셈처럼 값에 따라 실패하는 식을 확인하세요.";
        return kind == ExceptionMessage.PROXY_QUERY_FAILED
                ? new BusinessException(kind, message, error)
                : new StatementRefusedException(message, error);
    }

    // column 규칙은 투영만 줄인다 — 감춘 컬럼은 바깥 문장이 짚을 수 없어 그 값이 오류에 실리지 않는다.
    private static boolean filtersRows(boolean accessApplied, List<AccessShaper.AppliedRule> accessRules) {
        if (!accessApplied || accessRules == null) {
            return false;
        }
        for (AccessShaper.AppliedRule rule : accessRules) {
            if (!"column".equalsIgnoreCase(rule.type())) {
                return true;
            }
        }
        return false;
    }

    private static String codes(String sqlState, SQLException sqlError) {
        if (sqlState == null && (sqlError == null || sqlError.getErrorCode() == 0)) {
            return "";
        }
        StringBuilder codes = new StringBuilder(" (");
        if (sqlState != null) {
            codes.append("SQLState ").append(sqlState);
        }
        if (sqlError != null && sqlError.getErrorCode() != 0) {
            codes.append(sqlState != null ? ", " : "").append("오류 코드 ").append(sqlError.getErrorCode());
        }
        return codes.append(')').toString();
    }

    /**
     * @param columns   DB 문구에서 이름을 꺼내지 못했으면 빈 목록
     * @param reported  DB 가 보고한 이름 그대로 — 운영 로그용. 이름을 꺼내지 못했으면 {@code null}
     * @param dbMessage 신호가 실려 온 프레임의 메시지 — 래퍼가 아니라 그 원문이다
     */
    public record ColumnDenied(String message, List<String> columns, String reported, String dbMessage) {

        /** 응답에 싣는 문구 — 정책 문구 뒤에 DB 원문을 곁들인다. */
        public String detail() {
            return dbMessage == null || dbMessage.isBlank() ? message : message + " DB 오류: " + dbMessage;
        }
    }

    /**
     * DB 가 보고한 컬럼 이름(한정자는 뗀다). 이름 해소가 semantic 이름을 그 물리 컬럼으로 바꿨으면 semantic 이름에 물리 이름을 괄호로
     * 붙인다.
     */
    private static String reportedColumn(String reported,
            List<SqlAnalysisService.AppliedRewrite> appliedRewrites) {
        String bare = reported.substring(reported.lastIndexOf('.') + 1);
        if (bare.isEmpty()) {
            return reported;
        }
        for (SqlAnalysisService.AppliedRewrite applied : appliedRewrites) {
            if ("COLUMN".equals(applied.kind()) && applied.to() != null && applied.from() != null
                    && applied.to().equalsIgnoreCase(bare)) {
                return applied.from().equalsIgnoreCase(bare) ? applied.from() : applied.from() + " (" + bare + ")";
            }
        }
        return bare;
    }

    /** @param name DB 문구에서 꺼내지 못했으면 {@code null} */
    private record UnknownColumn(String name, String dbMessage) {
    }

    /**
     * 열 규칙이 걸린 테이블 — 보이는 목록을 quvi-data 가 모르는 테이블(semantic 이름에, 물리 이름이 다르면 괄호로 물리 이름)과, 아는
     * 테이블마다 본문이 쓸 수 있는 이름 중 가려진 것(소문자) → 실행 전 판정과 같은 거부 응답 표기.
     */
    public record ColumnRuleTables(List<String> unknownList, Map<String, Map<String, String>> hiddenByTable) {

        public static final ColumnRuleTables NONE = new ColumnRuleTables(List.of(), Map.of());

        public ColumnRuleTables {
            unknownList = unknownList != null ? List.copyOf(unknownList) : List.of();
            hiddenByTable = hiddenByTable != null ? Map.copyOf(hiddenByTable) : Map.of();
        }

        public boolean isEmpty() {
            return unknownList.isEmpty() && hiddenByTable.isEmpty();
        }

        public ColumnRuleTables plus(ColumnRuleTables other) {
            List<String> unknown = new ArrayList<>(unknownList);
            other.unknownList.stream().filter(t -> !unknown.contains(t)).forEach(unknown::add);
            Map<String, Map<String, String>> hidden = new LinkedHashMap<>();
            hiddenByTable.forEach((t, names) -> hidden.computeIfAbsent(t, k -> new LinkedHashMap<>()).putAll(names));
            other.hiddenByTable.forEach((t, names) -> hidden.computeIfAbsent(t, k -> new LinkedHashMap<>()).putAll(names));
            return new ColumnRuleTables(unknown, hidden);
        }

        /** DB 가 이 이름(한정자 없이)을 못 찾았을 때 원인으로 짚을 테이블 — 비면 열 권한과 무관한 실패다. */
        List<String> refusing(String name) {
            List<String> tables = new ArrayList<>(unknownList);
            String lowered = name.toLowerCase(Locale.ROOT);
            hiddenByTable.forEach((table, names) -> {
                if (names.containsKey(lowered) && !tables.contains(table)) {
                    tables.add(table);
                }
            });
            return tables;
        }

        /** 목록을 아는 테이블들이 이 이름(한정자 없이)에 붙이는 거부 응답 표기 — 비면 그 이름을 가린 아는 테이블이 없다. */
        List<String> references(String name) {
            List<String> references = new ArrayList<>();
            String lowered = name.toLowerCase(Locale.ROOT);
            hiddenByTable.values().forEach(names -> {
                String reference = names.get(lowered);
                if (reference != null && !references.contains(reference)) {
                    references.add(reference);
                }
            });
            return references;
        }
    }

    /** 예외 chain 을 끝까지 훑는다 — JDBC 원문은 래퍼 메시지가 아니라 cause 에 있다. */
    private static UnknownColumn unknownColumn(Throwable throwable) {
        for (Throwable at = throwable; at != null; at = (at.getCause() == at ? null : at.getCause())) {
            String message = at.getMessage();
            if (message == null || message.isBlank()) {
                continue;
            }
            for (Pattern pattern : UNKNOWN_COLUMN_PATTERNS) {
                Matcher matcher = pattern.matcher(message);
                if (matcher.find()) {
                    return new UnknownColumn(matcher.group(1), message);
                }
            }
            if (at instanceof SQLException sql && saysUnknownColumn(sql)) {
                return new UnknownColumn(nameIn(message), message);
            }
        }
        return null;
    }

    private static boolean saysUnknownColumn(SQLException error) {
        String state = error.getSQLState();
        if (state != null && UNKNOWN_COLUMN_STATES.contains(state.toUpperCase(Locale.ROOT))) {
            return true;
        }
        return error.getErrorCode() == TDS_UNKNOWN_COLUMN
                && TDS_DRIVER_PACKAGES.stream().anyMatch(error.getClass().getName()::startsWith);
    }

    // 첫 줄만 본다 — PostgreSQL 은 다음 줄의 힌트에 다른 컬럼 이름을 싣는다.
    private static String nameIn(String message) {
        String first = message.strip().lines().findFirst().orElse("");
        for (Pattern pattern : List.of(QUOTED_NAME, QUALIFIED_NAME)) {
            Matcher matcher = pattern.matcher(first);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        return null;
    }
}
