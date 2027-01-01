package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.Token;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alter;
import com.daquv.quvi.sqlast.exp.Create;
import com.daquv.quvi.sqlast.exp.Drop;
import com.daquv.quvi.sqlast.exp.Grant;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Revoke;
import com.daquv.quvi.sqlast.exp.Table;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 쓰기 문장의 한정자 없는 테이블 이름 앞에 DB Source 의 schema 를 붙인다(DB-C7) — session 에 기본 schema 가 없는 방언에서
 * 그것이 할 일을 문장이 대신한다. 이미 한정한 이름·CTE·별칭·방언의 가짜 테이블({@code DUAL})·시스템 카탈로그·테이블이 아닌
 * 이름(시퀀스·함수·인덱스·사용자)은 그대로 둔다.
 *
 * <p>던지지 않는다. 못 읽은 문장·조각은 원문 그대로다 — 붙인 자리 밖은 바이트 단위로 원문이다.
 */
@Slf4j
public final class WriteSchemaQualifier {

    // 인용 없이 써도 이름 그대로 읽히는 모양 — 읽기의 이름 해소가 schema 를 붙이는 방식(맨이름)과 같다.
    private static final Pattern BARE = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_$#]*");

    private WriteSchemaQualifier() {
    }

    /** @param rewrites 한정한 이름마다 하나 — {@code from} 은 적힌 그대로의 이름, {@code to} 는 schema 를 붙인 이름 */
    public record Qualified(String sql, List<ExecutionRewrite> rewrites) {
    }

    /** @param schema 비었으면 원문 그대로 돌아온다 */
    public static String qualify(String sql, String dialectToken, String schema) {
        return qualifyWithTrace(sql, dialectToken, schema).sql();
    }

    /** @param schema 비었으면 원문 그대로 돌아온다 */
    public static Qualified qualifyWithTrace(String sql, String dialectToken, String schema) {
        if (sql == null || sql.isBlank() || schema == null || schema.isBlank()) {
            return new Qualified(sql, List.of());
        }
        try {
            Dialect dialect = Dialect.of(dialectToken);
            String prefix = (BARE.matcher(schema).matches() ? schema : Identifier.of(schema, true).sql(dialect)) + ".";
            SqlRewrite rewrite = SqlRewrite.of(sql);
            Map<String, ExecutionRewrite> traced = new LinkedHashMap<>();
            for (List<Token> segment : SqlCompiler.statements(sql, dialect)) {
                int offset = segment.get(0).start();
                String text = sql.substring(offset, segment.get(segment.size() - 1).end());
                if (SqlCompiler.hasExecutableComment(text, dialect)) {
                    continue;
                }
                for (Expression root : parsed(text, dialect)) {
                    for (Table table : unqualifiedTables(root, dialect)) {
                        int at = offset + table.identifier().start();
                        rewrite.replaceRange(at, at, prefix);
                        String written = sql.substring(at, offset + table.identifier().end());
                        traced.putIfAbsent(written, ExecutionRewrite.sl(written, prefix + written, null));
                    }
                }
            }
            return new Qualified(rewrite.apply(), List.copyOf(traced.values()));
        } catch (RuntimeException e) {
            log.debug("쓰기 문장의 schema 한정 실패 — 원문 그대로 둔다", e);
            return new Qualified(sql, List.of());
        }
    }

    private static List<Expression> parsed(String text, Dialect dialect) {
        try {
            return SqlAst.parseStatements(text, dialect);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static List<Table> unqualifiedTables(Expression root, Dialect dialect) {
        Set<Expression> notTables = notTables(root);
        Set<String> ctes = WriteBreakdown.cteNamesOf(root);
        Set<String> aliases = new HashSet<>();
        for (Table table : root.findAll(Table.class)) {
            if (table.aliasName() != null) {
                aliases.add(table.aliasName().toLowerCase(Locale.ROOT));
            }
        }
        return root.findAll(Table.class).stream()
                .filter(table -> table.identifier() != null && table.identifier().hasSpan()
                        && table.node("db") == null && table.node("catalog") == null
                        && table.qualifiersInNameToken().isEmpty()
                        && !notTables.contains(table)
                        && !dialect.isPseudoTable(table)
                        && !isSystemCatalog(dialect.token(), table.name().toLowerCase(Locale.ROOT))
                        && !isSessionLocal(dialect.token(), table.name())
                        && !ctes.contains(table.name().toLowerCase(Locale.ROOT))
                        // `UPDATE x … FROM t x` 의 x 는 별칭이다 — 한정하면 없는 테이블이 된다. 제 별칭을 단 이름은 테이블이다.
                        && (table.aliasName() != null || !aliases.contains(table.name().toLowerCase(Locale.ROOT))))
                .toList();
    }

    // 소유자가 따로 있어 어느 계정에서나 한정 없이 읽히는 카탈로그 — DB Source 의 schema 로 한정하면 찾지 못한다.
    // 같은 접두로 시작하는 사용자 테이블도 한정되지 않지만, 그러면 엔진이 거절하고 롤백된다.
    private static boolean isSystemCatalog(String dialect, String name) {
        return switch (dialect) {
            case "oracle" -> name.startsWith("all_") || name.startsWith("user_") || name.startsWith("dba_")
                    || name.startsWith("cdb_") || name.startsWith("v$") || name.startsWith("gv$");
            case "cubrid" -> name.startsWith("db_") || name.startsWith("_db_");
            case "sybase", "sap_iq", "tsql" -> name.matches("sys[a-z0-9]*");
            default -> false;
        };
    }

    // SQL Server 의 임시 테이블(#t·##t)과 테이블 변수(@t)는 어느 schema 에도 없다 — 붙이면 @t 는 문법 오류가 된다.
    private static boolean isSessionLocal(String dialect, String name) {
        return "tsql".equals(dialect) && (name.startsWith("#") || name.startsWith("@"));
    }

    /** 테이블 자리의 node 이지만 테이블이 아닌 것의 이름 — 정의·권한 문장이 시퀀스·함수·인덱스·스키마를 가리킨다. */
    private static Set<Expression> notTables(Expression root) {
        Set<Expression> out = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Create create : root.findAll(Create.class)) {
            if (!isTableKind(create.string("kind"))) {
                addPresent(out, create.node("this"));
            }
        }
        for (Alter alter : root.findAll(Alter.class)) {
            if (!isTableKind(alter.string("kind"))) {
                addPresent(out, alter.node("this"));
            }
        }
        for (Drop drop : root.findAll(Drop.class)) {
            if (!isTableKind(drop.string("kind"))) {
                out.addAll(drop.list("expressions"));
            }
        }
        for (Expression node : root.walk()) {
            boolean grants = node instanceof Grant || node instanceof Revoke;
            if (grants && !WriteBreakdown.grantsOnTable(node.string("kind"))) {
                out.addAll(node.list("securables"));
            }
        }
        return out;
    }

    private static boolean isTableKind(String kind) {
        return kind != null && WriteBreakdown.TABLE_KINDS.contains(WriteBreakdown.nounOf(kind));
    }

    private static void addPresent(Set<Expression> into, Expression node) {
        if (node != null) {
            into.add(node);
        }
    }
}
