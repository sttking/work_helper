package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sql.analyze.SqlCompiler.SideEffect;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.Token;
import com.daquv.quvi.sqlast.TokenType;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alter;
import com.daquv.quvi.sqlast.exp.BooleanLiteral;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.ColumnDef;
import com.daquv.quvi.sqlast.exp.Command;
import com.daquv.quvi.sqlast.exp.Constraint;
import com.daquv.quvi.sqlast.exp.Create;
import com.daquv.quvi.sqlast.exp.Delete;
import com.daquv.quvi.sqlast.exp.Drop;
import com.daquv.quvi.sqlast.exp.Grant;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Insert;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Merge;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Revoke;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.TruncateTable;
import com.daquv.quvi.sqlast.exp.Update;
import com.daquv.quvi.sqlast.exp.Values;
import com.daquv.quvi.sqlast.exp.Var;
import com.daquv.quvi.sqlast.exp.When;
import com.daquv.quvi.sqlast.exp.Where;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 쓰기 문장의 Query Breakdown — 사람이 승인하기 전에 보는 사실. 문장마다 하나, 순서대로다.
 *
 * <p>던지지 않는다. 읽지 못한 것은 원문 그대로 {@code rawEntries} 에 남고 {@code partial} 이 선다 — 요약이 빠뜨린 사실로
 * 쓰기가 승인되면 안 되므로, 모르는 것은 버리지 않고 모른다고 보인다. 이름은 적힌 그대로다(인용부호만 벗긴다).
 */
@Slf4j
public record WriteBreakdown(List<Statement> statements) {

    /**
     * @param action      문장의 동사. 정의·삭제·변경은 종류까지 붙는다({@code DROP TABLE}). 통째로 못 읽은 글이면 null
     * @param reason      조회 모양인데 읽기 전용이 아닌 이유 — 그 밖은 null
     * @param tablesKnown 닿는 테이블을 다 읽었다. 읽지 못한 조각·동적 SQL·프로시저 호출·이름 해석을 바꾸는 설정이 있으면 false
     */
    public record Statement(String sql, String action, String reason, List<String> targets,
            List<Map<String, Object>> filters, boolean everyRow, List<Map<String, Object>> values,
            Map<String, Object> insertQuery, List<String> outsideEffects, List<String> permission,
            List<String> rawEntries, boolean partial, Set<String> touchedTables, boolean tablesKnown) {
    }

    /** INSERT 의 VALUES 행은 이만큼만 싣고 전체 개수를 따로 단다. */
    static final int ROWS_LISTED = 20;

    public boolean partial() {
        return statements.stream().anyMatch(Statement::partial);
    }

    public boolean tablesKnown() {
        return statements.stream().allMatch(Statement::tablesKnown);
    }

    public Set<String> touchedTables() {
        Set<String> union = new LinkedHashSet<>();
        statements.forEach(statement -> union.addAll(statement.touchedTables()));
        return union;
    }

    /** 응답 wire 모양 — 소비자가 읽는 키 이름은 계약이다. {@code scale} 은 실행 계획을 묻는 호출자가 단다. */
    public Map<String, Object> toWire() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Statement statement : statements) {
            Map<String, Object> item = new LinkedHashMap<>();
            putPresent(item, "action", statement.action());
            putPresent(item, "reason", statement.reason());
            putPresent(item, "target", statement.targets());
            putPresent(item, "filters", statement.filters());
            if (statement.everyRow()) {
                item.put("every_row", true);
            }
            putPresent(item, "values", statement.values());
            putPresent(item, "insert_query", statement.insertQuery());
            putPresent(item, "outside_effects", statement.outsideEffects());
            putPresent(item, "permission", statement.permission());
            putPresent(item, "raw", statement.rawEntries());
            item.put("partial", statement.partial());
            items.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("statements", items);
        out.put("partial", partial());
        return out;
    }

    private static void putPresent(Map<String, Object> into, String key, Object value) {
        if (value == null || (value instanceof List<?> list && list.isEmpty())
                || (value instanceof Map<?, ?> map && map.isEmpty())) {
            return;
        }
        into.put(key, value);
    }

    public static WriteBreakdown extract(String sql, String dialectToken) {
        if (sql == null || sql.isBlank()) {
            return unreadable(sql == null ? "" : sql);
        }
        try {
            Dialect dialect = Dialect.of(dialectToken);
            List<List<Token>> segments = SqlCompiler.statements(sql, dialect);
            if (segments.isEmpty()) {
                return unreadable(sql);
            }
            List<Statement> statements = new ArrayList<>();
            for (List<Token> segment : segments) {
                String text = sql.substring(segment.get(0).start(), segment.get(segment.size() - 1).end());
                statements.addAll(segment(text, dialect));
            }
            return new WriteBreakdown(List.copyOf(statements));
        } catch (RuntimeException e) {
            log.debug("쓰기 분해 실패 — 원문 하나로 묻는다", e);
            return unreadable(sql);
        }
    }

    /** 통째로 못 읽은 문장 중 데이터·정의만 다루는 것의 첫 낱말 — 여기 없는 문장(DO·CALL·PREPARE·EXPLAIN …)은 코드를 돌릴 수 있다. */
    private static final Set<String> DATA_VERBS = Set.of(
            "INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "REPLACE", "TRUNCATE", "WITH", "SELECT", "COPY",
            "RENAME", "COMMENT", "LOCK", "ANALYZE", "REFRESH", "OPTIMIZE");

    /** 본문에 코드가 없는 정의의 종류 — 여기 없는 종류를 만들면 그 안에서 신원을 바꾸는 코드를 뒤 문장이 부를 수 있다. */
    private static final Set<String> PLAIN_CREATE_KINDS = Set.of(
            "TABLE", "VIEW", "INDEX", "SEQUENCE", "SCHEMA", "DATABASE", "TABLESPACE", "SYNONYM", "DOMAIN", "TYPE",
            "STATISTICS", "USER", "ROLE", "LOGIN", "GROUP");

    /** 고쳐도 session·계정의 설정이 바뀌지 않는 종류. */
    private static final Set<String> PLAIN_ALTER_KINDS = Set.of(
            "TABLE", "VIEW", "INDEX", "SEQUENCE", "SCHEMA", "DOMAIN", "TYPE");

    /** {@code SET}·{@code ALTER SESSION SET} 이 바꿔도 되는 설정 — 이름이 여기 없으면 신원을 바꾸는지 모르는 것이다. */
    private static final Set<String> PLAIN_SETTINGS = Set.of(
            "SEARCH_PATH", "SCHEMA", "CURRENT_SCHEMA", "TRANSACTION", "CONSTRAINTS", "TIME", "TIMEZONE", "TIME_ZONE",
            "DATESTYLE", "INTERVALSTYLE", "STATEMENT_TIMEOUT", "LOCK_TIMEOUT", "WORK_MEM", "MAINTENANCE_WORK_MEM",
            "NOCOUNT", "XACT_ABORT", "IDENTITY_INSERT", "DATEFORMAT", "FOREIGN_KEY_CHECKS", "UNIQUE_CHECKS",
            "NLS_DATE_FORMAT", "NLS_TIMESTAMP_FORMAT", "NLS_NUMERIC_CHARACTERS");

    /** 신원을 가리키는 이름 — 설정 이름으로든 {@code SET ROLE} 의 말로든. */
    private static final Set<String> IDENTITY_WORDS = Set.of(
            "ROLE", "ROLES", "SECONDARY", "AUTHORIZATION", "SESSION_AUTHORIZATION", "SESSION_USER", "PROXY");

    /** 세미콜론 없이 이어 쓴 문장에서 신원을 바꾸거나 코드를 돌리는 말. */
    private static final Set<String> CONTROL_WORDS = Set.of(
            "EXEC", "EXECUTE", "CALL", "REVERT", "SETUSER", "COMMIT", "ROLLBACK");

    /**
     * 부르거나 고치면 설정을 바꾸거나 SQL 문자열을 돌리는 이름 — {@code *} 로 끝나면 접두다. {@code pg_settings} 는 UPDATE 가
     * {@code set_config} 로 풀리는 뷰다.
     */
    private static final Set<String> IDENTITY_NAMES = Set.of(
            "SET_CONFIG", "PG_SETTINGS", "QUERY_TO_XML*", "TS_STAT", "TS_REWRITE", "DBLINK*", "CROSSTAB*", "CONNECTBY",
            "XPATH_TABLE", "DBMS_SESSION", "DBMS_SQL", "DBMS_SYS_SQL", "DBMS_XMLGEN", "DBMS_XMLQUERY",
            "SP_EXECUTESQL", "SP_SETAPPROLE", "SP_UNSETAPPROLE", "OPENQUERY", "OPENROWSET");

    /**
     * 승인된 쓰기의 문장이 transaction 을 끝내거나 session 신원을 바꿀 수 있는가. 막을 것을 세지 않고 돌려도 되는 것을 센다 —
     * 같은 일을 하는 표기({@code SET LOCAL "role"}, {@code DO}, {@code set_config})는 끝이 없어, 읽지 못하거나 모르는 문장은 true 다.
     * 이름은 따옴표를 벗기고 대소문자 없이 견준다.
     *
     * <p>함정: DB 에 이미 있는 함수·트리거의 안은 보이지 않는다 — 그것은 실행 뒤의 신원 확인
     * ({@code JdbcSubjectSession#keep})과 DB 의 EXECUTE 권한이 맡는다.
     */
    public static boolean controlsSession(String sql, String dialectToken) {
        try {
            Dialect dialect = Dialect.of(dialectToken);
            if (SqlCompiler.hasExecutableComment(sql, dialect)) {
                return true;
            }
            for (List<Token> statement : SqlCompiler.statements(sql, dialect)) {
                if (escapesIdentifier(statement)
                        || statement.stream().anyMatch(token -> matches(nameOf(token), IDENTITY_NAMES))) {
                    return true;
                }
                String text = sql.substring(statement.get(0).start(), statement.get(statement.size() - 1).end());
                for (Expression root : SqlAst.parseStatements(text, dialect)) {
                    if (!keepsSession(root, tokens(slice(text, root), dialect))) {
                        return true;
                    }
                }
            }
            return false;
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static boolean keepsSession(Expression root, List<Token> tokens) {
        if (tokens.isEmpty()) {
            return false;
        }
        if (root instanceof Grant || root instanceof Revoke) {
            // GRANT EXECUTE 의 EXECUTE 는 권한 이름이다.
            return true;
        }
        if (hasWord(tokens, CONTROL_WORDS)) {
            return false;
        }
        if (root instanceof Create create) {
            return create.string("kind") != null && PLAIN_CREATE_KINDS.contains(nounOf(create.string("kind")));
        }
        if (root instanceof Alter alter) {
            return alter.string("kind") != null && PLAIN_ALTER_KINDS.contains(nounOf(alter.string("kind")));
        }
        if (root instanceof Insert || root instanceof Update || root instanceof Delete || root instanceof Merge
                || root instanceof TruncateTable || root instanceof Drop || AstNodes.isQuery(root)) {
            return true;
        }
        String verb = nameOf(tokens.get(0));
        if ("SET".equals(verb)) {
            return setsPlainly(tokens, 1);
        }
        if ("ALTER".equals(verb)) {
            return tokens.size() > 3 && "SESSION".equals(nameOf(tokens.get(1))) && "SET".equals(nameOf(tokens.get(2)))
                    && setsPlainly(tokens, 3);
        }
        if ("USE".equals(verb)) {
            return tokens.stream().noneMatch(token -> IDENTITY_WORDS.contains(nameOf(token)));
        }
        return DATA_VERBS.contains(verb);
    }

    private static boolean setsPlainly(List<Token> tokens, int from) {
        int at = from;
        if (at < tokens.size() && Set.of("LOCAL", "SESSION").contains(nameOf(tokens.get(at)))) {
            at++;
        }
        return at < tokens.size() && PLAIN_SETTINGS.contains(nameOf(tokens.get(at)))
                && tokens.stream().noneMatch(token -> IDENTITY_WORDS.contains(nameOf(token)));
    }

    /** {@code U&"\0072ole"} — 적힌 글자가 이름이 아니라 견줄 수 없다. */
    private static boolean escapesIdentifier(List<Token> tokens) {
        for (int index = 0; index + 2 < tokens.size(); index++) {
            Token quoted = tokens.get(index + 2);
            if (isWord(tokens.get(index), "U") && quoted.type() == TokenType.QUOTED_IDENTIFIER
                    && tokens.get(index).end() + 1 == quoted.start()) {
                return true;
            }
        }
        return false;
    }

    /** 이름 토큰의 대문자 이름, 따옴표는 벗긴다. 이름이 아니면 빈 글. */
    private static String nameOf(Token token) {
        String text = token.text();
        if (token.type() == TokenType.QUOTED_IDENTIFIER) {
            return (text.length() > 1 && !Character.isLetterOrDigit(text.charAt(0)) && text.charAt(0) != '_'
                    ? text.substring(1, text.length() - 1) : text).toUpperCase(Locale.ROOT);
        }
        return token.type() == TokenType.IDENTIFIER || token.type() == TokenType.KEYWORD
                ? text.toUpperCase(Locale.ROOT) : "";
    }

    private static boolean matches(String name, Set<String> names) {
        return !name.isEmpty() && names.stream().anyMatch(known -> known.endsWith("*")
                ? name.startsWith(known.substring(0, known.length() - 1)) : name.equals(known));
    }

    /** transaction 을 끝내거나 중간에 되돌리는 문장의 첫 낱말 — {@code BEGIN}·{@code START} 는 따로 가른다. */
    private static final Set<String> TRANSACTION_END_VERBS = Set.of(
            "COMMIT", "ROLLBACK", "SAVEPOINT", "RELEASE", "ABORT");

    /** {@code BEGIN}·{@code END} 뒤에 와서 transaction 을 여닫는 말 — 그 밖의 둘은 PL/SQL·T-SQL 블록의 낱말이다. */
    private static final Set<String> TRANSACTION_BEGIN_WORDS = Set.of(
            "TRANSACTION", "TRAN", "WORK", "ISOLATION", "READ", "DEFERRABLE", "NOT", "DEFERRED", "IMMEDIATE",
            "EXCLUSIVE", "AND");

    /**
     * 문장이 transaction 을 끝내거나 열거나 되돌리는가 — 쓰기는 한 transaction 에서 도는데, 이런 문장은 그 앞까지를 따로
     * commit 하거나 되돌려 전부 아니면 전무를 깬다. 읽을 수 없으면 false: 못 읽은 조각은 분해가 원문으로 보인다.
     */
    public static boolean controlsTransaction(String sql, String dialectToken) {
        try {
            for (List<Token> statement : SqlCompiler.statements(sql, Dialect.of(dialectToken))) {
                String verb = statement.get(0).text().toUpperCase(Locale.ROOT);
                String second = statement.size() > 1 ? statement.get(1).text().toUpperCase(Locale.ROOT) : "";
                if (TRANSACTION_END_VERBS.contains(verb) || "START".equals(verb)
                        || (("BEGIN".equals(verb) || "END".equals(verb)) && (statement.size() == 1
                                || TRANSACTION_BEGIN_WORDS.contains(second)))) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static WriteBreakdown unreadable(String sql) {
        return new WriteBreakdown(List.of(new Statement(sql, null, null, List.of(), List.of(), false, List.of(), null,
                List.of(), List.of(), List.of(sql), true, Set.of(), false)));
    }

    /** 세미콜론으로 가른 한 토막 — T-SQL 처럼 세미콜론 없이 이어 쓴 문장은 여기서 다시 갈린다. */
    private static List<Statement> segment(String text, Dialect dialect) {
        List<Statement> out = new ArrayList<>();
        if (SqlCompiler.hasExecutableComment(text, dialect)) {
            // 토크나이저가 주석으로 버린 안쪽을 DB 는 실행한다 — 트리로 읽은 것이 실행될 것의 전부가 아니다.
            Draft draft = new Draft(text, text, dialect);
            draft.action = firstWord(text, dialect);
            draft.reason = sqlReason(text, dialect);
            draft.raw(text);
            draft.scanStatement(text);
            out.add(draft.statement());
            return out;
        }
        for (Expression root : SqlAst.parseStatements(text, dialect)) {
            out.add(new Draft(text, slice(text, root), dialect).read(root));
        }
        return out;
    }

    private static String slice(String text, Expression node) {
        return node.hasSpan() ? text.substring(node.start(), Math.min(node.end(), text.length())) : text;
    }

    private static String firstWord(String text, Dialect dialect) {
        List<Token> tokens = tokens(text, dialect);
        return tokens.isEmpty() ? null : tokens.get(0).text().toUpperCase(Locale.ROOT);
    }

    private static String sqlReason(String text, Dialect dialect) {
        SqlCompiler.Compilation compilation = SqlCompiler.compile(text, dialect.token());
        return Boolean.FALSE.equals(compilation.readOnly()) && !compilation.errors().isEmpty()
                ? compilation.errors().get(0) : null;
    }

    private static List<Token> tokens(String text, Dialect dialect) {
        try {
            List<Token> tokens = new ArrayList<>(dialect.tokenizer(text).tokenize());
            tokens.removeIf(token -> token.type() == TokenType.EOF);
            return tokens;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    // 정의 종류별 사실. 명사는 파서가 대문자로 접은 종류의 마지막 낱말(두 낱말 명사는 그대로)이다.

    /** 본문이 코드라 읽지 않는 종류 — 본문은 원문 조각이다. */
    private static final Set<String> BODY_KINDS = Set.of(
            "FUNCTION", "PROCEDURE", "PROC", "TRIGGER", "PACKAGE", "PACKAGE BODY", "TYPE BODY", "EVENT", "TASK",
            "RULE", "MACRO", "AGGREGATE", "OPERATOR", "ROUTINE", "PIPE", "STREAM", "POLICY", "LIBRARY", "ASSEMBLY");

    private static final Set<String> PRINCIPAL_KINDS = Set.of("USER", "ROLE", "LOGIN", "GROUP");

    /** 이름이 테이블처럼 읽히는 종류 — 닿는 테이블로 센다. */
    static final Set<String> TABLE_KINDS = Set.of("TABLE", "VIEW");

    /** 지우면 그 아래 테이블이 이름 없이 함께 사라지는 종류. */
    private static final Set<String> CONTAINER_KINDS = Set.of("SCHEMA", "DATABASE", "CATALOG", "TABLESPACE");

    private static final Map<String, String> OUTSIDE_KINDS = Map.ofEntries(
            Map.entry("EXTENSION", "loads extension code into the DB server"),
            Map.entry("SERVER", "connects the DB to an outside server"),
            Map.entry("DATA WRAPPER", "connects the DB to outside data sources"),
            Map.entry("USER MAPPING", "stores credentials for an outside server"),
            Map.entry("DIRECTORY", "maps a server file path into the DB"),
            Map.entry("DATABASE LINK", "connects to another database"),
            Map.entry("STAGE", "points at outside file storage"),
            Map.entry("LOCATION", "points at outside file storage"),
            Map.entry("CONNECTION", "connects to an outside service"),
            Map.entry("INTEGRATION", "connects to an outside service"),
            Map.entry("CREDENTIAL", "stores credentials for an outside service"),
            Map.entry("SECRET", "stores credentials for outside storage"),
            Map.entry("LIBRARY", "loads native code into the DB server"),
            Map.entry("ASSEMBLY", "loads native code into the DB server"));

    /** 정의 옵션에 있으면 테이블이 DB 밖의 저장소·서버에 닿는다는 낱말. */
    private static final Set<String> OUTSIDE_OPTION_WORDS = Set.of(
            "LOCATION", "SERVER", "CONNECTION", "URL", "CREDENTIALS", "STORAGE_INTEGRATION", "DIRECTORY", "INFILE",
            "PROGRAM", "EXTERNAL");

    /** 정의 옵션에 있으면 다른 테이블에 닿는데 그 테이블을 읽지 않은 낱말 — 그 옵션은 원문 조각이다. */
    private static final Set<String> TABLE_OPTION_WORDS = Set.of("SELECT", "INHERITS", "LIKE", "CLONE", "OWNED");

    /** ClickHouse 에서 데이터를 그 서버의 로컬 저장소에 두는 엔진 — 나머지는 밖이나 다른 테이블에 닿는다. */
    private static final Set<String> LOCAL_ENGINES = Set.of("LOG", "TINYLOG", "STRIPELOG", "MEMORY", "NULL", "SET", "JOIN");

    private static final Set<String> TRANSACTION_VERBS = Set.of("COMMIT", "ROLLBACK", "SAVEPOINT", "RELEASE", "END", "ABORT");

    private static final Set<String> BEGIN_TRANSACTION_WORDS = Set.of(
            "TRANSACTION", "TRAN", "WORK", "ISOLATION", "READ", "DEFERRED", "IMMEDIATE", "EXCLUSIVE");

    /** 설정 이름에 이 낱말이 들면 뒤 문장의 한정자 없는 이름이 다른 테이블로 풀린다. */
    private static final Set<String> NAME_RESOLUTION_SETTINGS = Set.of(
            "SEARCH_PATH", "SCHEMA", "CURRENT_SCHEMA", "CURRENT_PATH", "PATH", "DATABASE", "CATALOG");

    /** 쓰기 문장의 인자 중 값·조건이 이미 filters·values·insertQuery 로 실리는 자리. */
    private static final Set<String> WRITE_PLACED_KEYS = Set.of(
            "where", "on", "expressions", "expression", "conflict", "top", "order", "limit", "offset", "fetch");

    /** 한 문장의 사실을 모으는 자리. {@code text} 는 span 의 기준이 된 원문, {@code sql} 은 이 문장의 원문이다. */
    private static final class Draft {
        private final String text;
        private final String sql;
        private final Dialect dialect;
        private String action;
        private String reason;
        private final List<String> targets = new ArrayList<>();
        private final List<Map<String, Object>> filters = new ArrayList<>();
        private boolean everyRow;
        private final List<Map<String, Object>> values = new ArrayList<>();
        private Map<String, Object> insertQuery;
        private final Set<String> outside = new LinkedHashSet<>();
        private final Set<String> permission = new LinkedHashSet<>();
        private final List<String> raw = new ArrayList<>();
        private final Set<String> touched = new LinkedHashSet<>();
        private boolean tablesKnown = true;
        private boolean partial;
        private Map<String, String> aliases = Map.of();
        private Set<String> cteNames = Set.of();

        Draft(String text, String sql, Dialect dialect) {
            this.text = text;
            this.sql = sql;
            this.dialect = dialect;
        }

        Statement statement() {
            return new Statement(sql, action, reason, List.copyOf(new LinkedHashSet<>(targets)), List.copyOf(filters),
                    everyRow, List.copyOf(values), insertQuery, List.copyOf(outside), List.copyOf(permission),
                    List.copyOf(raw), partial, Collections.unmodifiableSet(new LinkedHashSet<>(touched)), tablesKnown);
        }

        Statement read(Expression root) {
            aliases = aliasesOf(root);
            cteNames = cteNamesOf(root);
            for (SideEffect effect : SqlCompiler.sideEffects(root, dialect.token())) {
                sideEffect(effect);
            }
            if (root instanceof Command command) {
                command(command);
            } else if (root instanceof Insert insert) {
                insert(insert);
            } else if (root instanceof Update update) {
                update(update);
            } else if (root instanceof Delete delete) {
                delete(delete);
            } else if (root instanceof Merge merge) {
                merge(merge);
            } else if (root instanceof TruncateTable truncate) {
                action = "TRUNCATE";
                for (Expression table : truncate.list("expressions")) {
                    target(table);
                }
                touchAll(truncate);
                everyRow = true;
                options(truncate.node("options"), false);
                cascades(truncate.node("options"));
            } else if (root instanceof Drop drop) {
                drop(drop);
            } else if (root instanceof Create create) {
                create(create);
            } else if (root instanceof Alter alter) {
                alter(alter);
            } else if (root instanceof Grant || root instanceof Revoke) {
                grant(root);
            } else if (AstNodes.isQuery(root)) {
                action = root instanceof Values ? "VALUES" : "SELECT";
                reason = sqlReason(sql, dialect);
                touchAll(root);
            } else {
                action = firstWord(sql, dialect);
                raw(sql);
                scanStatement(sql);
            }
            if (root instanceof Insert || root instanceof Update || root instanceof Delete || root instanceof Merge
                    || root instanceof Create) {
                unreachedQueries(root, root);
            }
            if (root.node("outputInto") != null) {
                targets.add(nameOf(root.node("outputInto")));
            }
            Expression unread = root.node("unread");
            if (unread != null) {
                // 남은 토막에 조건이 있었을 수 있다 — 모든 행이라고 단정하지 않는다.
                everyRow = false;
                rawPart(unread);
            }
            return statement();
        }

        // ── 문장 종류별 ──────────────────────────────────────────────

        private void insert(Insert insert) {
            action = insert.string("verb") == null ? "INSERT" : insert.string("verb");
            target(insert.node("this"));
            touchAll(insert);
            List<String> columns = names(insert.list("columns"));
            Expression source = insert.node("expression");
            if (source instanceof Values rows) {
                values.add(rows(columns, rows));
            } else if (source != null) {
                if (!columns.isEmpty()) {
                    values.add(Map.of("columns", columns));
                }
                insertQuery = queryBreakdown(source);
            }
            if (insert.flag("defaultValues")) {
                values.add(Map.of("default_values", true));
            }
            assignments(insert.list("expressions"), Map.of());
            Expression conflict = insert.node("conflict");
            if (conflict != null) {
                String kind = conflict.flag("duplicate") ? "ON DUPLICATE KEY UPDATE"
                        : conflict.flag("nothing") ? "DO NOTHING" : "DO UPDATE";
                if (conflict.flag("nothing")) {
                    values.add(Map.of("on_conflict", kind));
                }
                assignments(conflict.list("expressions"), Map.of("on_conflict", kind));
                where(conflict.node("where"), "on_conflict");
            }
        }

        private void update(Update update) {
            action = "UPDATE";
            touchAll(update);
            Expression source = update.node("this");
            List<String> qualifiers = new ArrayList<>();
            for (Expression item : update.list("expressions")) {
                for (Column column : item.node("this").findAll(Column.class)) {
                    if (column.qualifier() != null) {
                        qualifiers.add(column.qualifier());
                    }
                }
            }
            if (qualifiers.isEmpty() || !(source instanceof Table)) {
                target(source);
            } else {
                qualifiers.forEach(qualifier -> targets.add(writtenTable(update, qualifier)));
            }
            assignments(update.list("expressions"), Map.of());
            where(update.node("where"), "where");
            joinConditions(update);
            boolean limited = rowLimits(update);
            everyRow = update.node("where") == null && !restrictedByJoin(update) && !limited;
        }

        private void delete(Delete delete) {
            action = "DELETE";
            touchAll(delete);
            List<Expression> named = delete.list("tables");
            if (!named.isEmpty()) {
                named.forEach(this::target);
            } else {
                Expression source = delete.node("this");
                target(source);
                if (delete.node("using") != null && source != null) {
                    // MySQL `DELETE FROM t1, t2 USING …` — FROM 의 목록이 모두 지울 대상이다.
                    for (Expression join : source.list("joins")) {
                        if (join instanceof Join plain && plain.on() == null) {
                            target(plain.target());
                        }
                    }
                }
            }
            where(delete.node("where"), "where");
            joinConditions(delete);
            boolean limited = rowLimits(delete);
            everyRow = delete.node("where") == null && !restrictedByJoin(delete) && !limited;
        }

        private void merge(Merge merge) {
            action = "MERGE";
            target(merge.node("this"));
            touchAll(merge);
            where(merge.node("on"), "on");
            for (Expression branch : merge.list("expressions")) {
                When when = (When) branch;
                String label = (when.flag("matched") ? "MATCHED" : "NOT MATCHED")
                        + (when.string("source") == null ? "" : " BY " + when.string("source"))
                        + (when.node("condition") == null ? "" : " AND " + source(when.node("condition")));
                Expression then = when.node("then");
                if (then instanceof Update update) {
                    assignments(update.list("expressions"), Map.of("when", label));
                    if (update.flag("star")) {
                        values.add(Map.of("when", label, "action", "UPDATE SET *"));
                    }
                    if (update.node("where") != null) {
                        values.add(Map.of("when", label, "where", source(update.node("where").node("this"))));
                    }
                    if (update.node("deleteWhere") != null) {
                        values.add(Map.of("when", label, "action", "DELETE",
                                "where", source(update.node("deleteWhere").node("this"))));
                    }
                } else if (then instanceof Insert insert) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("when", label);
                    item.put("action", "INSERT");
                    if (insert.node("expression") instanceof Values rows) {
                        item.putAll(rows(names(insert.list("columns")), rows));
                    } else if (insert.flag("star")) {
                        item.put("columns", List.of("*"));
                    } else if (insert.flag("defaultValues")) {
                        item.put("default_values", true);
                    }
                    if (insert.node("where") != null) {
                        item.put("where", source(insert.node("where").node("this")));
                    }
                    values.add(item);
                } else if (then instanceof Var word) {
                    values.add(Map.of("when", label, "action", word.string("this")));
                } else if (then instanceof Command command) {
                    rawPart(command);
                }
            }
        }

        private void drop(Drop drop) {
            String kind = drop.string("kind");
            String noun = nounOf(kind);
            action = "DROP " + kind;
            for (Expression name : drop.list("expressions")) {
                targets.add(nameOf(name));
                if (TABLE_KINDS.contains(noun) && name instanceof Table table) {
                    touch(table);
                }
            }
            if (drop.node("on") != null) {
                targets.add(nameOf(drop.node("on")));
                touch((Table) drop.node("on"));
            }
            if (PRINCIPAL_KINDS.contains(noun)) {
                permission.add("drops " + kind.toLowerCase(Locale.ROOT) + " " + String.join(", ", names(drop.list("expressions"))));
            }
            if (CONTAINER_KINDS.contains(noun)) {
                tablesKnown = false;
            }
            options(drop.node("options"), false);
            cascades(drop.node("options"));
        }

        private void create(Create create) {
            String kind = create.string("kind");
            String noun = nounOf(kind);
            action = "CREATE " + kind;
            Expression name = create.node("this");
            if (name != null) {
                targets.add(nameOf(name));
            }
            if (TABLE_KINDS.contains(noun)) {
                touchAll(create);
            } else {
                for (String key : List.of("on", "for")) {
                    if (create.node(key) instanceof Table table) {
                        touch(table);
                    }
                }
            }
            if (create.node("on") != null) {
                targets.add(nameOf(create.node("on")));
            }
            for (Expression element : create.list("schema")) {
                if (element instanceof ColumnDef column) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("column", ((Identifier) column.node("this")).name());
                    if (column.string("constraints") != null) {
                        item.put("definition", column.string("constraints"));
                    }
                    values.add(item);
                } else if (element instanceof Constraint constraint) {
                    values.add(Map.of("constraint", constraint.string("this")));
                }
            }
            if (!create.list("columns").isEmpty()) {
                values.add(Map.of("columns", names(create.list("columns"))));
            }
            if (create.node("expression") != null) {
                insertQuery = queryBreakdown(create.node("expression"));
                if (!AstNodes.isQuery(create.node("expression"))) {
                    // `AS TABLE t`·`AS EXECUTE p` — 조회로 읽히지 않은 자리에 테이블이 있다.
                    rawPart(create.node("expression"));
                }
            }
            outsideKind(kind);
            if (PRINCIPAL_KINDS.contains(noun)) {
                permission.add("creates " + kind.toLowerCase(Locale.ROOT) + " " + nameOf(name)
                        + optionsSuffix(create.node("options")));
            }
            if ("TRIGGER".equals(noun)) {
                permission.add("trigger " + nameOf(name) + " runs its code on later changes to a table");
            }
            if (BODY_KINDS.contains(noun)) {
                bodyPart(create.node("options"));
            } else {
                options(create.node("options"), "VIEW".equals(noun));
                options(create.node("tail"), false);
            }
            if ("SCHEMA".equals(noun) && create.node("options") != null) {
                List<Token> tokens = tokens(create.node("options").string("this"), dialect);
                for (int index = 0; index + 1 < tokens.size(); index++) {
                    if (isWord(tokens.get(index), "AUTHORIZATION")) {
                        permission.add("makes " + tokens.get(index + 1).text() + " the owner of schema " + nameOf(name));
                    }
                }
            }
        }

        /** 만들거나 바꾸는 객체의 종류만으로 DB 밖에 닿는 사실. */
        private void outsideKind(String kind) {
            String fact = OUTSIDE_KINDS.get(nounOf(kind));
            if (fact != null) {
                outside.add(action + " " + fact);
            }
            if (kind.contains("FOREIGN") || kind.contains("EXTERNAL")) {
                outside.add(action + " reads data kept outside the DB");
            }
        }

        private void alter(Alter alter) {
            String kind = alter.string("kind");
            String noun = nounOf(kind);
            action = "ALTER " + kind;
            Expression name = alter.node("this");
            targets.add(nameOf(name));
            outsideKind(kind);
            if (TABLE_KINDS.contains(noun)) {
                touchAll(alter);
            }
            if (BODY_KINDS.contains(noun)) {
                alter.list("actions").forEach(this::bodyPart);
                return;
            }
            List<Expression> steps = alter.list("actions");
            // VIEW 의 변경은 질의이고 ClickHouse 의 UPDATE·DELETE 는 행을 바꾼다 — 거기 적힌 url = '…' 은 옵션이 아니라 컬럼이다.
            String firstChange = steps.isEmpty() ? null : firstWord(steps.get(0).string("this"), dialect);
            boolean setsOptions = !"VIEW".equals(noun) && !"UPDATE".equals(firstChange) && !"DELETE".equals(firstChange);
            List<String> changes = new ArrayList<>();
            for (Expression step : steps) {
                String change = step.string("this");
                changes.add(change);
                List<Token> tokens = tokens(change, dialect);
                for (Expression reference : step.list("references")) {
                    touch((Table) reference);
                }
                if (setsOptions) {
                    changedOption(change, tokens);
                }
                if (hasWord(tokens, TABLE_OPTION_WORDS)) {
                    rawPart(step);
                    continue;
                }
                values.add(Map.of("change", change));
                scanTokens(change);
                cascades(step);
                for (int index = 0; index + 1 < tokens.size(); index++) {
                    if (isWord(tokens.get(index), "OWNER") && isWord(tokens.get(index + 1), "TO")) {
                        permission.add("changes the owner of " + nameOf(name) + ": " + change);
                    }
                    if ((isWord(tokens.get(index), "ATTACH") || isWord(tokens.get(index), "DETACH")
                            || isWord(tokens.get(index), "EXCHANGE"))
                            && isWord(tokens.get(index + 1), "PARTITION") && index + 2 < tokens.size()) {
                        // 다른 테이블을 이 테이블의 파티션으로 붙이거나 뗀다 — 이름은 읽었지만 한정자까지는 토큰으로만 본다.
                        touched.add(qualifiedAt(tokens, index + 2));
                    }
                }
            }
            if (PRINCIPAL_KINDS.contains(noun)) {
                permission.add("alters " + kind.toLowerCase(Locale.ROOT) + " " + nameOf(name)
                        + (changes.isEmpty() ? "" : ": " + String.join(", ", changes)));
            }
        }

        private void grant(Expression node) {
            boolean revoke = node instanceof Revoke;
            action = revoke ? "REVOKE" : "GRANT";
            String kind = node.string("kind");
            List<String> securables = new ArrayList<>();
            for (Expression securable : node.list("securables")) {
                String name = nameOf(securable);
                securables.add(name);
                targets.add(name);
                if (name.contains("*") || !grantsOnTable(kind)) {
                    // 스키마·DB·와일드카드에 거는 권한은 그 아래 어느 테이블에 닿는지 이름으로 말하지 않는다.
                    tablesKnown = false;
                } else {
                    touch((Table) securable);
                }
            }
            List<String> privileges = words(node.list("privileges"));
            if (securables.isEmpty()) {
                targets.addAll(privileges);
            }
            String on = securables.isEmpty() ? ""
                    : " on " + (kind == null ? "" : kind + " ") + String.join(", ", securables);
            permission.add((revoke ? "revokes " : "grants ") + String.join(", ", privileges) + on
                    + (revoke ? " from " : " to ") + String.join(", ", words(node.list("principals")))
                    + optionsSuffix(node.node("options")));
        }

        private void command(Command command) {
            String verb = command.string("this").toUpperCase(Locale.ROOT);
            action = verb;
            List<Token> tokens = tokens(sql, dialect);
            String second = tokens.size() > 1 ? tokens.get(1).text().toUpperCase(Locale.ROOT) : "";
            String text = collapse(sql);
            if (TRANSACTION_VERBS.contains(verb) || ("START".equals(verb) && "TRANSACTION".equals(second))
                    || ("BEGIN".equals(verb) && (tokens.size() == 1 || BEGIN_TRANSACTION_WORDS.contains(second)))) {
                return;
            }
            if ("SET".equals(verb) || "SETUSER".equals(verb) || ("ALTER".equals(verb) && "SESSION".equals(second))) {
                if ("SETUSER".equals(verb) || hasWord(tokens, IDENTITY_WORDS)) {
                    permission.add("switches the session identity: " + text);
                } else if (hasWord(tokens, NAME_RESOLUTION_SETTINGS)) {
                    // 뒤 문장의 한정자 없는 이름이 다른 schema 의 테이블로 풀린다 — 적힌 이름만으로는 닿는 테이블을 모른다.
                    tablesKnown = false;
                }
                scanTokens(sql);
                return;
            }
            if ("USE".equals(verb)) {
                if (hasWord(tokens, IDENTITY_WORDS)) {
                    permission.add("switches the session identity: " + text);
                }
                tablesKnown = false;
                return;
            }
            if (("EXECUTE".equals(verb) || "EXEC".equals(verb)) && "AS".equals(second)) {
                permission.add("switches the session identity: " + text);
                return;
            }
            if ("REVERT".equals(verb)) {
                permission.add("returns to the session's original identity");
                return;
            }
            if ("DETACH".equals(verb)) {
                return;
            }
            raw(sql);
            scanStatement(sql);
            if ("SELECT".equals(verb) || "WITH".equals(verb)) {
                reason = sqlReason(sql, dialect);
            }
        }

        // ── 조각 ─────────────────────────────────────────────────────

        /** 읽지 않은 정의 옵션 — DB 밖·다른 테이블에 닿는 낱말이 없으면 원문으로 보이는 설정일 뿐이다. */
        private void options(Expression part, boolean view) {
            if (!(part instanceof Command command)) {
                return;
            }
            String option = command.string("this");
            List<Token> tokens = tokens(option, dialect);
            for (Expression reference : command.list("references")) {
                touch((Table) reference);
            }
            scanTokens(option);
            for (Token token : tokens) {
                if (isAnyWord(token, OUTSIDE_OPTION_WORDS)) {
                    outside.add(action + " " + token.text() + " points outside the DB: " + option);
                    break;
                }
            }
            engine(tokens);
            if (hasWord(tokens, TABLE_OPTION_WORDS) || (view && "clickhouse".equals(dialect.token())
                    && !tokens.isEmpty() && isWord(tokens.get(0), "TO"))) {
                rawPart(command);
            }
        }

        /** 변경에는 컬럼 이름도 섞여 온다({@code ADD COLUMN url text}) — 정의 옵션과 달리 값을 받은 낱말만 옵션으로 본다. */
        private void changedOption(String change, List<Token> tokens) {
            int depth = 0;
            for (int index = 0; index + 1 < tokens.size(); index++) {
                Token token = tokens.get(index);
                if (token.type() == TokenType.L_PAREN) {
                    depth++;
                } else if (token.type() == TokenType.R_PAREN) {
                    depth--;
                } else if (depth == 0 && isAnyWord(token, OUTSIDE_OPTION_WORDS)) {
                    TokenType next = tokens.get(index + 1).type();
                    boolean valued = next == TokenType.EQ || next == TokenType.STRING
                            || (next == TokenType.L_PAREN && index + 2 < tokens.size()
                                    && tokens.get(index + 2).type() == TokenType.STRING)
                            // Oracle 외부 테이블의 `DEFAULT DIRECTORY d`
                            || (isWord(token, "DIRECTORY") && index > 0 && isWord(tokens.get(index - 1), "DEFAULT"));
                    if (valued) {
                        outside.add(action + " " + token.text() + " points outside the DB: " + change);
                        break;
                    }
                }
            }
            // ClickHouse 는 엔진을 ALTER 로 바꾸지 못한다 — 거기서 ENGINE 은 컬럼 이름이다.
            if ("mysql".equals(dialect.token())) {
                engine(tokens);
            }
        }

        /** {@code ENGINE = 이름} — ClickHouse 는 엔진이 데이터를 어디에 두는지 정하고, MySQL 은 FEDERATED·CONNECT 가 밖이다. */
        private void engine(List<Token> tokens) {
            for (int index = 0; index + 1 < tokens.size(); index++) {
                if (!isWord(tokens.get(index), "ENGINE")) {
                    continue;
                }
                int at = tokens.get(index + 1).type() == TokenType.EQ ? index + 2 : index + 1;
                if (at >= tokens.size()) {
                    return;
                }
                String engine = tokens.get(at).text().toUpperCase(Locale.ROOT);
                boolean outsideEngine = "clickhouse".equals(dialect.token())
                        ? !engine.endsWith("MERGETREE") && !LOCAL_ENGINES.contains(engine)
                        : "mysql".equals(dialect.token()) && Set.of("FEDERATED", "CONNECT").contains(engine);
                if (outsideEngine) {
                    outside.add(action + " ENGINE = " + tokens.get(at).text()
                            + " keeps or reads its data outside this table");
                    tablesKnown = false;
                }
                return;
            }
        }

        /** 함수·프로시저·트리거의 본문 — 코드라 읽지 않는다. 정의자 권한으로 도는지는 토큰으로 본다. */
        private void bodyPart(Expression part) {
            if (part != null) {
                rawPart(part);
            }
        }

        /** 사실 문장의 주어 — {@code CREATE FUNCTION f}. */
        private String subject() {
            return targets.isEmpty() ? String.valueOf(action) : action + " " + targets.get(0);
        }

        private void rawPart(Expression part) {
            raw(part.hasSpan() ? text.substring(part.start(), Math.min(part.end(), text.length())) : part.string("this"));
            scanTokens(raw.get(raw.size() - 1));
        }

        private void raw(String verbatim) {
            raw.add(verbatim);
            partial = true;
            tablesKnown = false;
        }

        /** 통째로 읽지 않은 문장 — 토막의 사실에 더해, 여는 낱말이 DB 밖에 닿는 문장 모양인지 본다. */
        void scanStatement(String statement) {
            scanTokens(statement);
            List<Token> tokens = tokens(statement, dialect);
            if (tokens.isEmpty()) {
                return;
            }
            String first = tokens.get(0).text().toUpperCase(Locale.ROOT);
            String second = tokens.size() > 1 ? tokens.get(1).text().toUpperCase(Locale.ROOT) : "";
            if ("COPY".equals(first)) {
                if (hasWord(tokens, Set.of("PROGRAM"))) {
                    outside.add("COPY … PROGRAM runs a shell command on the DB server");
                } else if (copiesFile(tokens)) {
                    outside.add("COPY reads or writes a file on the DB server");
                }
            } else if ("LOAD".equals(first)) {
                outside.add("DATA".equals(second) || "XML".equals(second)
                        ? "LOAD " + second + " reads a file into a table"
                        : "LOAD loads a library or extension into the DB process");
            } else if ("BULK".equals(first)) {
                outside.add("BULK INSERT reads a server file into a table");
            } else if ("INSTALL".equals(first)) {
                outside.add("INSTALL downloads and installs an extension");
            } else if ("ATTACH".equals(first)) {
                outside.add("ATTACH opens another database file");
            } else if ("BACKUP".equals(first) || "DUMP".equals(first)) {
                outside.add(first + " writes a backup file");
            } else if ("RESTORE".equals(first)) {
                outside.add("RESTORE reads a backup file and replaces a database");
            }
        }

        /** 읽지 않은 토막의 토큰에서 보이는 사실 — SX-C5 호출, 셸·서버 파일, 정의자 권한. */
        void scanTokens(String fragment) {
            List<Token> tokens = tokens(fragment, dialect);
            boolean hidesTables = false;
            for (SideEffect effect : SqlCompiler.sideEffects(tokens, dialect.token())) {
                sideEffect(effect);
                hidesTables |= effect.hidesTables();
            }
            if (hidesTables && !raw.contains(fragment)) {
                raw(fragment);
            }
            for (int index = 0; index < tokens.size(); index++) {
                Token token = tokens.get(index);
                Token next = index + 1 < tokens.size() ? tokens.get(index + 1) : null;
                if (isWord(token, "XP_CMDSHELL") || token.text().toUpperCase(Locale.ROOT).endsWith(".XP_CMDSHELL")) {
                    outside.add("xp_cmdshell runs a shell command on the DB server");
                } else if (isWord(token, "SP_CONFIGURE")) {
                    outside.add("sp_configure changes server configuration");
                } else if (isWord(token, "INTO") && next != null && (isWord(next, "OUTFILE") || isWord(next, "DUMPFILE"))) {
                    outside.add("SELECT … INTO " + next.text().toUpperCase(Locale.ROOT) + " writes a server file");
                } else if (isWord(token, "SECURITY") && next != null && isWord(next, "DEFINER")) {
                    permission.add(subject() + " runs with its owner's privileges (SECURITY DEFINER)");
                } else if (index > 0 && isWord(token, "EXECUTE") && next != null && isWord(next, "AS")) {
                    permission.add(subject() + " runs as another identity (EXECUTE AS)");
                }
            }
        }

        private void sideEffect(SideEffect effect) {
            outside.add(effect.fact());
            if (effect.hidesTables()) {
                tablesKnown = false;
                // 문자열로 넘긴 SQL·테이블은 EXEC 로 돌린 동적 SQL 과 같이 읽지 못한다 — 그 호출을 원문 그대로 남긴다. 호출에 구간이
                // 없으면 구간을 아는 가장 가까운 바깥이다. 토큰에서 찾은 호출은 scanTokens 가 그 토막째 남긴다.
                Expression call = effect.node();
                while (call != null && !call.hasSpan()) {
                    call = call.parent();
                }
                if (effect.node() != null) {
                    raw(call == null ? sql : text.substring(call.start(), Math.min(call.end(), text.length())));
                }
            }
        }

        private void cascades(Expression options) {
            if (options != null && hasWord(tokens(options.string("this"), dialect), Set.of("CASCADE"))) {
                // 이 이름을 따르는 다른 테이블·뷰가 함께 바뀌는데 그 이름은 문장에 없다.
                tablesKnown = false;
            }
        }

        private void assignments(List<Expression> items, Map<String, Object> extra) {
            for (Expression item : items) {
                Map<String, Object> entry = new LinkedHashMap<>(extra);
                Expression column = item.node("this");
                Expression value = item.node("expression");
                entry.put("column", source(column));
                entry.put("value", ClauseBreakdown.valueSource(text, value));
                if (value instanceof Literal || value instanceof Null
                        || value instanceof BooleanLiteral) {
                    entry.put("literal", true);
                }
                values.add(entry);
            }
        }

        private Map<String, Object> rows(List<String> columns, Values rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            if (!columns.isEmpty()) {
                item.put("columns", columns);
            }
            List<List<String>> listed = new ArrayList<>();
            List<Expression> all = rows.list("expressions");
            for (Expression row : all.subList(0, Math.min(all.size(), ROWS_LISTED))) {
                List<String> cells = new ArrayList<>();
                for (Expression cell : row.list("expressions")) {
                    cells.add(source(cell));
                }
                listed.add(cells);
            }
            item.put("rows", listed);
            item.put("row_count", all.size());
            return item;
        }

        private Map<String, Object> queryBreakdown(Expression query) {
            try {
                Expression detached = query.copy();
                Map<String, Object> breakdown = ClauseBreakdown.extract(text, detached, dialect, SqlAnalyzer.features(detached));
                if (breakdown == null && AstNodes.isQuery(query)) {
                    // 분해가 나오지 않은 것도 실패와 같다. 트리는 읽혔고 닿는 테이블은 touchAll 이 이미 셌으므로 tablesKnown 은 그대로다.
                    raw.add(query.hasSpan() ? text.substring(query.start(), Math.min(query.end(), text.length())) : sql);
                    partial = true;
                }
                return breakdown;
            } catch (RuntimeException e) {
                // 분해가 실패해도 질의는 빠지지 않는다 — 원문 그대로 보인다.
                log.debug("INSERT 질의 분해 실패", e);
                rawPart(query);
                return null;
            }
        }

        private void where(Expression clause, String position) {
            if (clause == null) {
                return;
            }
            Expression predicate = clause instanceof Where ? clause.node("this") : clause;
            filters.addAll(ClauseBreakdown.predicates(text, predicate, position));
        }

        // 쓰기가 읽는 SELECT(FROM·USING 의 파생 테이블, 앞선 WITH)의 조건은 어느 자리에도 서지 않는다 — 읽은 조건과 섞으면
        // 거짓말이라 원문 조각으로 보이고 partial 을 세운다. 닿는 테이블은 touchAll 이 이미 셌으므로 tablesKnown 은 그대로다.
        private void unreachedQueries(Expression node, Expression write) {
            if (node != write && (node instanceof Select || node instanceof SetOperation)) {
                boolean conditioned = node.findAll(Select.class).stream().anyMatch(select ->
                        ClauseBreakdown.PREDICATE_CLAUSES.stream().anyMatch(clause -> select.node(clause) != null));
                if (conditioned) {
                    raw.add(node.hasSpan() ? text.substring(node.start(), Math.min(node.end(), text.length())) : sql);
                    partial = true;
                }
                return;
            }
            if (node == write) {
                // 조건·SET 값·삽입 질의는 이미 자기 자리에 원문으로 실렸다.
                for (String key : write.args().keySet()) {
                    if (WRITE_PLACED_KEYS.contains(key)) {
                        continue;
                    }
                    Object value = write.arg(key);
                    if (value instanceof Expression part) {
                        unreachedQueries(part, write);
                    } else if (value instanceof List<?> parts) {
                        parts.stream().filter(Expression.class::isInstance)
                                .forEach(part -> unreachedQueries((Expression) part, write));
                    }
                }
                return;
            }
            node.children().forEach(child -> unreachedQueries(child, write));
        }

        private void joinConditions(Expression statement) {
            for (Join join : statement.findAll(Join.class)) {
                if (join.on() != null && join.findAncestor(Select.class).isEmpty()) {
                    filters.addAll(ClauseBreakdown.predicates(text, join.on(), "join"));
                }
            }
        }

        // 행 수 제한과 그 정렬도 닿는 행을 정한다 — 조건이 없어도 모든 행이 아니고, 사람이 봐야 하므로 filters 에 싣는다.
        private boolean rowLimits(Expression statement) {
            boolean limited = false;
            Expression limit = statement.node("limit");
            for (String key : List.of("top", "order", "limit", "offset", "fetch")) {
                Expression clause = statement.node(key);
                if (clause == null || !clause.hasSpan()) {
                    continue;
                }
                // MySQL `LIMIT 10, 20` 은 건너뛰는 수까지 LIMIT 한 덩어리로 읽힌다 — 같은 글을 두 번 싣지 않는다.
                if ("offset".equals(key) && limit != null && limit.hasSpan() && limit.start() == clause.start()) {
                    continue;
                }
                filters.add(new LinkedHashMap<>(Map.of("raw_sql", source(clause), "clause", key)));
                limited |= !"order".equals(key);
            }
            return limited;
        }

        private static boolean restrictedByJoin(Expression statement) {
            for (Join join : statement.findAll(Join.class)) {
                if (join.findAncestor(Select.class).isEmpty() && (join.on() != null || !join.list("using").isEmpty())) {
                    return true;
                }
            }
            return false;
        }

        private void target(Expression source) {
            if (source instanceof Table table && table.identifier() != null) {
                targets.add(resolve(table));
            } else if (source != null) {
                // `UPDATE (SELECT …) SET …` — 쓰는 테이블은 그 안의 테이블이다.
                for (Table table : source.findAll(Table.class)) {
                    if (table.identifier() != null) {
                        targets.add(resolve(table));
                    }
                }
            }
        }

        private void touchAll(Expression root) {
            for (Table table : root.findAll(Table.class)) {
                touch(table);
            }
        }

        private void touch(Table table) {
            if (table.identifier() == null) {
                return;
            }
            String name = resolve(table);
            if (table.node("db") == null && cteNames.contains(name.toLowerCase(Locale.ROOT))) {
                return;
            }
            touched.add(name);
        }

        /** 한정자 없는 이름이 같은 문장의 테이블 별칭이면 그 테이블 — {@code UPDATE x … FROM t AS x}. */
        private String resolve(Table table) {
            String name = nameOf(table);
            return table.node("db") == null && table.node("alias") == null ? resolve(name) : name;
        }

        /** SET 컬럼의 한정자가 가리키는 테이블 — 별칭, 다음은 한정자 없이 적힌 테이블 이름. 스키마가 붙어 적혔으면 붙은 대로 돌려준다. */
        private String writtenTable(Update update, String qualifier) {
            if (aliases.containsKey(qualifier.toLowerCase(Locale.ROOT))) {
                return resolve(qualifier);
            }
            Set<String> named = new LinkedHashSet<>();
            for (Table table : update.findAll(Table.class)) {
                if (table.identifier() != null && table.node("alias") == null
                        && table.identifier().name().equalsIgnoreCase(qualifier)
                        && table.findAncestor(Select.class).isEmpty()) {
                    named.add(nameOf(table));
                }
            }
            // 같은 이름이 두 스키마에 있으면 어느 쪽인지 알 수 없다 — 적힌 한정자 그대로 둔다.
            return named.size() == 1 ? named.iterator().next() : resolve(qualifier);
        }

        private String resolve(String name) {
            return aliases.getOrDefault(name.toLowerCase(Locale.ROOT), name);
        }

        private String source(Expression node) {
            return node == null || !node.hasSpan() ? ""
                    : collapse(text.substring(node.start(), Math.min(node.end(), text.length())));
        }

        private static String optionsSuffix(Expression options) {
            return options == null ? "" : " " + options.string("this");
        }
    }

    // ── 공용 ─────────────────────────────────────────────────────────

    /** 별칭(소문자) → 테이블 이름. 한 별칭이 두 테이블에 쓰였으면(다른 스코프) 버린다 — 틀리게 푸느니 적힌 대로 둔다. */
    private static Map<String, String> aliasesOf(Expression root) {
        Map<String, String> aliases = new HashMap<>();
        Set<String> ambiguous = new LinkedHashSet<>();
        for (Table table : root.findAll(Table.class)) {
            String alias = table.aliasName();
            if (alias == null || table.identifier() == null) {
                continue;
            }
            String key = alias.toLowerCase(Locale.ROOT);
            String previous = aliases.put(key, nameOf(table));
            if (previous != null && !previous.equals(nameOf(table))) {
                ambiguous.add(key);
            }
        }
        ambiguous.forEach(aliases::remove);
        return aliases;
    }

    static Set<String> cteNamesOf(Expression root) {
        Set<String> names = new LinkedHashSet<>();
        for (CTE cte : root.findAll(CTE.class)) {
            if (cte.node("alias") instanceof TableAlias alias && alias.node("this") instanceof Identifier name) {
                names.add(name.name().toLowerCase(Locale.ROOT));
            }
        }
        return names;
    }

    /** 적힌 이름 — 한정자는 점으로 잇고 인용부호만 벗긴다. 이름이 아닌 node(주체 이름)는 그 원문이다. */
    private static String nameOf(Expression node) {
        if (node instanceof Table table) {
            List<String> parts = new ArrayList<>();
            for (String key : List.of("catalog", "db", "this")) {
                if (table.node(key) instanceof Identifier part) {
                    parts.add(part.name());
                }
            }
            return String.join(".", parts);
        }
        if (node instanceof Var word) {
            return word.string("this");
        }
        return node == null ? "" : node.kind();
    }

    private static List<String> names(List<Expression> identifiers) {
        List<String> names = new ArrayList<>();
        for (Expression identifier : identifiers) {
            names.add(identifier instanceof Identifier id ? id.name() : nameOf(identifier));
        }
        return names;
    }

    private static List<String> words(List<Expression> items) {
        return items.stream().map(item -> item.string("this")).toList();
    }

    /** 권한 문장의 대상이 테이블처럼 읽히는가 — 종류를 적지 않은 {@code GRANT … ON t} 도 그렇다. */
    static boolean grantsOnTable(String kind) {
        return kind == null || kind.equals("TABLE") || kind.equals("VIEW") || kind.equals("OBJECT");
    }

    static String nounOf(String kind) {
        for (String noun : List.of("DATABASE LINK", "PACKAGE BODY", "TYPE BODY", "DATA WRAPPER", "USER MAPPING")) {
            if (kind.endsWith(noun)) {
                return noun;
            }
        }
        return kind.substring(kind.lastIndexOf(' ') + 1);
    }

    private static boolean isWord(Token token, String word) {
        return (token.type() == TokenType.IDENTIFIER || token.type() == TokenType.KEYWORD)
                && token.text().equalsIgnoreCase(word);
    }

    private static boolean isAnyWord(Token token, Set<String> words) {
        return (token.type() == TokenType.IDENTIFIER || token.type() == TokenType.KEYWORD)
                && words.contains(token.text().toUpperCase(Locale.ROOT));
    }

    private static boolean hasWord(List<Token> tokens, Set<String> words) {
        return tokens.stream().anyMatch(token -> isAnyWord(token, words));
    }

    /** {@code COPY t FROM '/path'} — 따옴표 친 경로가 서버 파일이다. STDIN·STDOUT 은 연결로 오간다. */
    private static boolean copiesFile(List<Token> tokens) {
        for (int index = 0; index + 1 < tokens.size(); index++) {
            if ((isWord(tokens.get(index), "FROM") || isWord(tokens.get(index), "TO"))
                    && tokens.get(index + 1).type() == TokenType.STRING) {
                return true;
            }
        }
        return false;
    }

    private static String qualifiedAt(List<Token> tokens, int start) {
        StringBuilder name = new StringBuilder(tokens.get(start).text());
        for (int index = start + 1; index + 1 < tokens.size() && tokens.get(index).type() == TokenType.DOT; index += 2) {
            name.append('.').append(tokens.get(index + 1).text());
        }
        return name.toString();
    }

    private static String collapse(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }
}
