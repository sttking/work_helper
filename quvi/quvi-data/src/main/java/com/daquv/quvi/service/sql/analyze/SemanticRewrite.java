package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sl.manifest.ManifestColumns;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Delete;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Insert;
import com.daquv.quvi.sqlast.exp.Merge;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.Update;
import com.daquv.quvi.sqlast.exp.When;
import com.daquv.quvi.sqlast.exp.With;
import com.daquv.quvi.util.Strings;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * semantic layer 이름을 물리 이름으로 바꾼다 — {@code EXPRESSION('name')} → 그 본문, semantic table 이름 → 실테이블,
 * semantic column 이름 → 실컬럼.
 *
 * <p>expression 을 <b>먼저</b> 편다 — 본문은 agent 가 보는 이름(semantic table·semantic column 이름)으로 쓰여 있어 편 뒤에 다시 읽어
 * 이름 치환을 거쳐야 실행된다. 펴지 못하면({@link ExpressionRejection}) 문장 전체가 거부다.
 *
 * <p><b>이름 치환은 식별자 치환이다</b> — 하나만 빼고: 최종 SELECT 목록의 별칭 없는 semantic column 은 물리 컬럼 뒤에 쓴 이름을
 * 별칭({@code AS})으로 단다. 결과 헤더가 semantic column 이름으로 나가게 하려는 것이다. JOIN·CTE·서브쿼리를 만들지 않으므로 원문에 앵커가 남고,
 * {@link Applied} 목록만으로 "원문 → 실행문" 을 되짚을 수 있다. 그래서 실행문을 따로 보관하지
 * 않아도 된다.
 *
 * <p>그 성질 덕에 <b>바꾼 식별자 밖은 원문 그대로</b>다 — agent 가 쓴 문장이 우리 표기로 다시
 * 쓰이지 않는다. 그 문장은 고객 DB 로 나가고 self-correction 때 agent 에게 다시 보인다.
 */
@Slf4j
public final class SemanticRewrite {

    private SemanticRewrite() {
    }

    /**
     * @param kind   {@code TABLE} · {@code COLUMN} · {@code EXPRESSION}
     * @param target COLUMN 일 때 <b>어느 semantic table 로 매칭했는지</b> — 한정자 없는 컬럼은 문장의 FROM·JOIN 바인딩으로
     *               정해지고, 그 선택이 여기서만 드러난다.
     */
    public record Applied(String kind, String from, String to, String target) {
    }

    /**
     * @param sql       치환된 SQL. 바뀐 것이 없으면 원문과 같다
     * @param rejection null 이 아니면 펴지 못한 것이다 — sql 은 원문이고 실행하면 안 된다
     */
    public record Result(String sql, List<Applied> applied, ExpressionRejection rejection) {

        public Result(String sql, List<Applied> applied) {
            this(sql, applied, null);
        }

        public boolean changed() {
            return !applied.isEmpty();
        }
    }

    private record Reference(String from, String to) {
    }

    /**
     * @param elements        활성 semantic column 이름 → 물리 컬럼
     * @param inactiveColumns 질의 표면에서 내려간 semantic column 의 물리 컬럼. semantic 이름으로 바꾸지 않을 이름이다(SL-A1)
     */
    /** @param sourceSchema 그 소스의 기본 schema(DB-C7). 모르면 null */
    private record TableInfo(String realTable, String schemaName, String database, Object sourceId,
                             String sourceSchema, Map<String, String> elements, Set<String> inactiveColumns) {

        boolean inSourceSchema() {
            return sourceSchema != null && sourceSchema.equalsIgnoreCase(schemaName);
        }
    }

    public static Result apply(String sql, Expression parsed, Dialect dialect,
                               Map<String, Object> manifest) {
        return apply(sql, parsed, dialect, manifest, null);
    }

    /**
     * @param sourceId 소스 판정이 정한 문장의 소스(binding). 차 있으면 그 소스의 semantic table 만 읽는다 — 여러 소스에 있는 schema
     *                 없는 물리 이름도 그 소스의 테이블로 한정되고, 겹침 거부도 그 소스 안에서만 본다. null 이면 manifest 의 모든 소스다
     */
    public static Result apply(String sql, Expression parsed, Dialect dialect,
                               Map<String, Object> manifest, Long sourceId) {
        Map<String, TableInfo> semanticTables = semanticTablesOf(manifest, sourceId);
        List<Applied> applied = new ArrayList<>();
        Set<String> recorded = new LinkedHashSet<>();

        if (!ExpressionCalls.find(parsed).isEmpty()) {
            DeclaredNames outerDeclared = declaredNames(parsed, dialect);
            ExpressionExpansion.Outcome expanded = ExpressionExpansion.expand(sql, parsed, dialect,
                    expressions(manifest),
                    table -> tableKey(semanticTables, table, outerDeclared),
                    column -> qualifierKey(semanticTables, column),
                    (table, column) -> bodyTableHasColumn(semanticTables, table, column, dialect));
            if (expanded.rejection() != null) {
                return new Result(sql, List.of(), expanded.rejection());
            }
            Expression reparsed = reparse(expanded.sql(), dialect);
            if (reparsed == null) {
                return new Result(sql, List.of(), new ExpressionRejection(ExpressionRejection.EXPANSION_FAILED,
                        "EXPRESSION() 을 편 SQL 을 읽지 못했습니다 — 그 expr 을 직접 써 넣습니다."));
            }
            for (Applied a : expanded.applied()) {
                record(applied, recorded, a.kind(), a.from(), a.to(), a.target());
            }
            sql = expanded.sql();
            parsed = reparsed;
        }
        if (semanticTables.isEmpty()) {
            return new Result(sql, applied);
        }

        ExpressionRejection ambiguous = ambiguousTable(parsed, semanticTables, dialect);
        if (ambiguous != null) {
            return new Result(sql, List.of(), ambiguous);
        }
        SqlRewrite rewrite = SqlRewrite.of(sql);
        substituteWrapping(sql, parsed, semanticTables, dialect, rewrite, applied, recorded);
        return new Result(rewrite.isEmpty() ? sql : rewrite.apply(), applied);
    }

    /**
     * schema 없이 쓴 테이블 이름이 한 소스 안의 테이블 둘 이상에 맞으면 그 거부 — 물리 테이블 이름 둘 이상, 또는 한 semantic table 의
     * semantic 이름과 다른 semantic table 의 물리 테이블 이름. 아무 쪽으로나 풀면 다른 테이블의 행과 규칙이 걸린다 — 이름 그대로
     * 두면 DB 가 접속 기본 schema 로 고르는데, 그 값은 우리가 모른다.
     */
    private static ExpressionRejection ambiguousTable(Expression parsed, Map<String, TableInfo> semanticTables,
                                                      Dialect dialect) {
        DeclaredNames declared = declaredNames(parsed, dialect);
        for (Table table : parsed.findAll(Table.class)) {
            Identifier name = table.identifier();
            if (name == null || name.name() == null || table.node("db") != null
                    || declared.definesSourceOf(table)) {
                continue;
            }
            // semantic 이름이 맞는 쪽은 치환이 고를 그 하나다 — 저장·가져오기·병합 검사를 거치지 않은 버전에서는 그것이
            // 다른 semantic table 의 물리 이름과 겹칠 수 있고, 그대로 두면 semantic 이름 쪽이 오류 없이 이긴다.
            String bySemanticName = matchName(semanticTables.keySet(), name);
            Map<String, List<TableInfo>> bySource = new LinkedHashMap<>();
            for (Map.Entry<String, TableInfo> entry : semanticTables.entrySet()) {
                TableInfo info = entry.getValue();
                if (entry.getKey().equals(bySemanticName) || physicalMatches(info, name)) {
                    bySource.computeIfAbsent(String.valueOf(info.sourceId()), k -> new ArrayList<>()).add(info);
                }
            }
            // semantic 이름이 제 물리 이름과 같으면(이름을 비워 물리 이름으로 채운 것) 그 겹침도 물리 이름끼리의 것이다.
            TableInfo named = bySemanticName == null ? null : semanticTables.get(bySemanticName);
            boolean semanticShadow = named != null && !physicalMatches(named, name);
            for (List<TableInfo> matches : bySource.values()) {
                // 물리 이름만 둘 이상에 맞으면 DB 가 하듯 소스의 기본 schema 쪽이다. semantic 이름이 낀 겹침은 DB 에 기준이 없다.
                // 제 물리 이름과 같은 semantic 이름이 이 겹침에 있으면 치환은 그 테이블을 고르므로, 기본 schema 쪽도 그 테이블일
                // 때만 두 해석이 같다 — 아니면 semantic 이름으로 쓴 뜻과 DB 가 읽을 테이블이 갈린다.
                List<TableInfo> inSchema = matches.stream().filter(TableInfo::inSourceSchema).toList();
                if (matches.size() >= 2 && !semanticShadow && inSchema.size() == 1
                        && (named == null || matches.stream().noneMatch(info -> info == named)
                                || inSchema.get(0) == named)) {
                    continue;
                }
                Set<String> candidates = new LinkedHashSet<>();
                matches.forEach(info -> candidates.add(qualifiedName(info)));
                if (candidates.size() >= 2) {
                    return new ExpressionRejection(ExpressionRejection.AMBIGUOUS_TABLE,
                            "Table '" + name.sql(dialect) + "' matches more than one table: "
                                    + String.join(", ", candidates)
                                    + " — write it with its schema.");
                }
            }
        }
        return null;
    }

    private static boolean physicalMatches(TableInfo info, Identifier written) {
        return written.quoted() ? info.realTable().equals(written.name())
                : info.realTable().equalsIgnoreCase(written.name());
    }

    private static String qualifiedName(TableInfo info) {
        return info.schemaName() != null ? info.schemaName() + "." + info.realTable()
                : info.database() != null ? info.database() + "." + info.realTable() : info.realTable();
    }

    /**
     * {@code EXPRESSION('name')} 만 편다 — semantic table·semantic column 이름은 그대로 둔다. 사람이 쓴 문장을 그 표기 그대로 보관하되
     * 그때의 expression 정의는 박아 둘 때(Eval Case 의 Gold SQL) 쓴다.
     */
    public static Result expandOnly(String sql, Expression parsed, Dialect dialect, Map<String, Object> manifest) {
        Map<String, TableInfo> semanticTables = semanticTables(manifest);
        DeclaredNames outerDeclared = declaredNames(parsed, dialect);
        ExpressionExpansion.Outcome expanded = ExpressionExpansion.expand(sql, parsed, dialect, expressions(manifest),
                table -> tableKey(semanticTables, table, outerDeclared),
                column -> qualifierKey(semanticTables, column),
                (table, column) -> bodyTableHasColumn(semanticTables, table, column, dialect));
        return new Result(expanded.rejection() != null ? sql : expanded.sql(), expanded.applied(), expanded.rejection());
    }

    /** 부르는 SQL 의 테이블 자리 → semantic table 키. semantic table 이 아니면 소문자 이름. */
    private static String tableKey(Map<String, TableInfo> semanticTables, Table table, DeclaredNames declared) {
        String semanticTable = table.identifier() == null ? null
                : semanticTableOfTable(semanticTables, table, declared);
        if (semanticTable == null) {
            semanticTable = tableByRealTable(semanticTables, table.name());
        }
        return semanticTable != null ? semanticTable : table.name().toLowerCase(Locale.ROOT);
    }

    /** expression 본문의 서브쿼리가 읽는 실테이블이 그 컬럼을 가졌는가. Semantic Layer 밖의 테이블이면 false. */
    private static boolean bodyTableHasColumn(Map<String, TableInfo> semanticTables, Table table, Identifier column,
                                              Dialect dialect) {
        String key = table.identifier() == null ? null
                : semanticTableOfTable(semanticTables, table, new DeclaredNames(Set.of(), dialect));
        if (key == null) {
            return false;
        }
        TableInfo info = semanticTables.get(key);
        return info.elements().entrySet().stream()
                .anyMatch(e -> ExpressionCalls.namesColumn(column, e.getKey(), e.getValue()))
                || info.inactiveColumns().stream().anyMatch(c -> ExpressionCalls.namesColumn(column, null, c));
    }

    /**
     * expression 본문의 컬럼 한정자 → semantic table 키. 한정자에 schema 가 있으면 그 schema 의 테이블이 먼저다. 이름만 맞고
     * schema 가 다르면 다른 테이블이라 그 semantic table 로 풀지 않는다.
     */
    private static String qualifierKey(Map<String, TableInfo> semanticTables, Column column) {
        String qualifier = column.qualifier();
        String schema = column.node("db") instanceof Identifier db ? db.name() : null;
        if (schema == null) {
            return qualifierKey(semanticTables, qualifier);
        }
        String bySchema = tableInSchema(semanticTables, schema, qualifier);
        if (bySchema != null) {
            return bySchema;
        }
        String byName = qualifierKey(semanticTables, qualifier);
        TableInfo info = semanticTables.get(byName);
        boolean elsewhere = info != null && (info.schemaName() != null || info.database() != null)
                && !schema.equalsIgnoreCase(info.schemaName()) && !schema.equalsIgnoreCase(info.database());
        return elsewhere ? (schema + "." + qualifier).toLowerCase(Locale.ROOT) : byName;
    }

    /** 본문은 semantic table 이름으로 쓰지만 물리 이름도 받는다. */
    private static String qualifierKey(Map<String, TableInfo> semanticTables, String qualifier) {
        if (semanticTables.containsKey(qualifier)) {
            return qualifier;
        }
        String folded = null;
        for (String name : semanticTables.keySet()) {
            if (name.equalsIgnoreCase(qualifier)) {
                if (folded != null) {
                    folded = null;
                    break;
                }
                folded = name;
            }
        }
        if (folded != null) {
            return folded;
        }
        String byTable = tableByRealTable(semanticTables, qualifier);
        return byTable != null ? byTable : qualifier.toLowerCase(Locale.ROOT);
    }

    /**
     * Access Rule 조각의 이름 해소 — 표 자리와, 그 표를 가리키는 컬럼만 바꾼다.
     *
     * <p>컬럼을 고르는 법이 {@link #apply} 와 다르다. 저쪽은 한정자가 별칭이거나 없으면 전 semantic table 에서 첫
     * 매치를 고르는데, 조각의 무수식 컬럼은 대개 <b>규칙이 걸린 semantic table 자신</b>의 것이라 첫 매치가 남의 컬럼으로
     * 바꿔 버린다. 여기서는 컬럼이 속한 SELECT 의 소스로만 고른다 — 한정자가 그 SELECT(또는 바깥 SELECT)가 세운
     * 이름이면 그 소스의 semantic table, 한정자가 없으면 그 SELECT 의 소스가 semantic table 하나뿐일 때만 그 semantic table 이다.
     * 소스가 없는 SELECT(조각을 싸는 자리)의 컬럼과 {@code outerColumns} 에 든 무수식 컬럼은 규칙 semantic table 의
     * 것이라 건드리지 않는다 — 그쪽은 셰이퍼가 그 semantic table 의 semantic column 으로 맞춘다.
     *
     * @param outerColumns 규칙 semantic table 의 컬럼 이름(소문자, semantic column 이름과 물리 이름 둘 다). subquery 안에서
     *                     한정자 없이 쓰인 이 이름은 상관 참조다
     * @param sourceId     조각을 보낼 소스(binding). {@link #apply} 의 것과 같다 — null 이면 manifest 의 모든 소스다
     */
    public static Result applyToRuleFragment(String sql, Expression parsed, Dialect dialect,
                                             Map<String, Object> manifest, Set<String> outerColumns,
                                             Object sourceId) {
        Map<String, TableInfo> semanticTables = semanticTablesOf(manifest, sourceId);
        if (semanticTables.isEmpty()) {
            return new Result(sql, List.of());
        }
        DeclaredNames declared = declaredNames(parsed, dialect);
        // Select 의 hashCode 는 트리 전체를 훑는다 — 컬럼마다 찾으면 문장 크기의 제곱이 된다. 같은 트리의 노드라 identity 로 찾는다.
        Map<Select, Map<String, String>> sourcesBySelect = new IdentityHashMap<>();
        for (Select select : parsed.findAll(Select.class)) {
            sourcesBySelect.put(select, sourceTables(select, semanticTables, declared));
        }

        SqlRewrite rewrite = SqlRewrite.of(sql);
        List<Applied> applied = new ArrayList<>();
        Set<String> recorded = new LinkedHashSet<>();
        for (Expression node : parsed.walk()) {
            if (node instanceof Table table) {
                substituteTable(table, semanticTables, declared, dialect, rewrite, applied, recorded);
            } else if (node instanceof Column column) {
                substituteFragmentColumn(column, semanticTables, declared, sourcesBySelect, outerColumns,
                        rewrite, applied, recorded);
            }
        }
        return new Result(rewrite.isEmpty() ? sql : rewrite.apply(), applied);
    }

    /**
     * 그 SELECT 가 FROM·JOIN 에 직접 세운 이름 → semantic table. 이름은 별칭이 있으면 별칭, 없으면 쓰인 테이블 이름이다
     * (소문자). semantic table 이 아닌 소스는 값이 {@code null} 로 들어간다 — 소스 개수를 셀 때 같이 세야 한다.
     */
    private static Map<String, String> sourceTables(Select select, Map<String, TableInfo> semanticTables,
                                                    DeclaredNames declared) {
        Map<String, String> out = new LinkedHashMap<>();
        List<Expression> sources = new ArrayList<>();
        if (select.from() != null && select.from().node("this") != null) {
            sources.add(select.from().node("this"));
        }
        for (Expression join : select.joins()) {
            if (join.node("this") != null) {
                sources.add(join.node("this"));
            }
        }
        for (Expression source : sources) {
            String key;
            String semanticTable = null;
            if (source instanceof Table table) {
                key = table.aliasName() != null ? table.aliasName() : table.name();
                if (table.identifier() != null) {
                    semanticTable = semanticTableOfTable(semanticTables, table, declared);
                    if (semanticTable == null) {
                        semanticTable = tableByRealTable(semanticTables, table.name());
                    }
                }
            } else {
                key = source.node("alias") instanceof TableAlias alias
                        && alias.node("this") instanceof Identifier identifier ? identifier.name() : null;
            }
            out.put(key == null ? "\u0000" + out.size() : key.toLowerCase(Locale.ROOT), semanticTable);
        }
        return out;
    }

    /** 물리 이름으로 쓰인 테이블의 semantic table — 하나로 정해질 때만. */
    private static String tableByRealTable(Map<String, TableInfo> semanticTables, String table) {
        if (table == null) {
            return null;
        }
        List<String> matches = new ArrayList<>();
        for (Map.Entry<String, TableInfo> entry : semanticTables.entrySet()) {
            if (entry.getValue().realTable().equalsIgnoreCase(table)) {
                matches.add(entry.getKey());
            }
        }
        return onePhysical(semanticTables, matches);
    }

    private static void substituteFragmentColumn(Column column, Map<String, TableInfo> semanticTables,
                                                 DeclaredNames declared,
                                                 Map<Select, Map<String, String>> sourcesBySelect,
                                                 Set<String> outerColumns, SqlRewrite rewrite,
                                                 List<Applied> applied, Set<String> recorded) {
        String name = column.name();
        if (name == null || column.identifier() == null || !column.identifier().hasSpan()) {
            return;
        }
        Select owner = column.findAncestor(Select.class).orElse(null);
        if (owner == null) {
            return;
        }
        Identifier qualifier = column.node("table") instanceof Identifier node ? node : null;
        String semanticTableName = null;
        boolean qualifierIsTableName = false;
        if (qualifier != null) {
            // 상관 참조는 바깥 SELECT 가 세운 이름을 가리킨다 — 가까운 SELECT 부터 바깥으로 찾는다.
            for (Select at = owner; at != null && semanticTableName == null;
                 at = at.findAncestor(Select.class).orElse(null)) {
                Map<String, String> sources = sourcesBySelect.getOrDefault(at, Map.of());
                String key = qualifier.name() == null ? null : qualifier.name().toLowerCase(Locale.ROOT);
                if (key != null && sources.containsKey(key)) {
                    semanticTableName = sources.get(key);
                    if (semanticTableName == null) {
                        return;
                    }
                }
            }
            if (semanticTableName == null) {
                semanticTableName = semanticTableOf(semanticTables, qualifier, declared);
                qualifierIsTableName = semanticTableName != null;
            }
        } else {
            Map<String, String> sources = sourcesBySelect.getOrDefault(owner, Map.of());
            if (sources.size() != 1
                    || outerColumns.contains(name.toLowerCase(Locale.ROOT))) {
                return;
            }
            semanticTableName = sources.values().iterator().next();
        }
        if (semanticTableName == null) {
            return;
        }
        replaceColumn(column, qualifier, qualifierIsTableName, semanticTableName, semanticTables, rewrite, applied,
                recorded);
    }

    /**
     * semantic table·semantic column 이름을 물리 이름으로. 컬럼의 semantic table 은 문장이 FROM·JOIN 에 세운 바인딩이 정한다.
     */
    private static void substituteWrapping(String sql, Expression parsed, Map<String, TableInfo> semanticTables,
                                           Dialect dialect, SqlRewrite rewrite,
                                           List<Applied> applied, Set<String> recorded) {
        DeclaredNames declared = declaredNames(parsed, dialect);
        Map<String, Expression> cteBodies = new HashMap<>();
        for (CTE cte : parsed.findAll(CTE.class)) {
            if (cte.node("alias") instanceof TableAlias alias && alias.node("this") instanceof Identifier id
                    && id.name() != null) {
                cteBodies.putIfAbsent(id.name().toLowerCase(Locale.ROOT), cte.node("this"));
            }
        }
        // sourcesBySelect 와 같은 이유로 identity 로 찾는다.
        Map<Expression, Map<String, Binding>> bindings = new IdentityHashMap<>();
        for (Select select : parsed.findAll(Select.class)) {
            bindings.put(select, boundTables(select, semanticTables, declared, cteBodies));
        }
        for (Expression node : parsed.walk()) {
            if (isWriteScope(node)) {
                bindings.put(node, bound(writeSources(node), semanticTables, declared, cteBodies));
            }
        }
        // 한 번만 훑는다 — 보고 목록이 <b>원문 순서</b>로 쌓여야 소비자가 그 자리에 표시할 때
        // 위에서 아래로 읽힌다.
        for (Expression node : parsed.walk()) {
            if (node instanceof Table table) {
                substituteTable(table, semanticTables, declared, dialect, rewrite, applied, recorded);
            } else if (node instanceof Column column) {
                substituteColumn(sql, column, semanticTables, declared, bindings, dialect, rewrite, applied, recorded);
            } else if (node instanceof Insert insert) {
                substituteInsertColumns(insert, semanticTables, declared, rewrite, applied, recorded);
            }
        }
    }

    /**
     * 컬럼 이름을 묶는 자리 — SELECT, 그리고 쓰기 문장(UPDATE·DELETE·MERGE)의 바깥. MERGE 가지 안의 UPDATE 는 MERGE 의 대상·원천을 읽는다.
     * INSERT 는 자리가 아니다 — 그 안 SELECT 의 컬럼은 쓰는 테이블을 부를 수 없고, 열 목록은 {@link #substituteInsertColumns} 가 맡는다.
     */
    private static boolean isScope(Expression node) {
        return node instanceof Select || isWriteScope(node);
    }

    private static boolean isWriteScope(Expression node) {
        return node instanceof Merge
                || ((node instanceof Update || node instanceof Delete) && !(node.parent() instanceof When));
    }

    private static Expression scopeOf(Expression node) {
        for (Expression at = node.parent(); at != null; at = at.parent()) {
            if (isScope(at)) {
                return at;
            }
        }
        return null;
    }

    // 쓰는 테이블과 함께 읽는 테이블 — UPDATE … FROM, DELETE … USING, MySQL 의 JOIN, MERGE … USING.
    private static List<Expression> writeSources(Expression scope) {
        List<Expression> sources = new ArrayList<>();
        for (String key : List.of("this", "from", "using")) {
            Expression node = scope.args().get(key) instanceof Expression e ? e : null;
            Expression source = node instanceof From from ? from.node("this") : node;
            if (source != null) {
                sources.add(source);
                for (Expression join : source.list("joins")) {
                    if (join.node("this") != null) {
                        sources.add(join.node("this"));
                    }
                }
            }
        }
        for (Expression join : scope.list("joins")) {
            if (join.node("this") != null) {
                sources.add(join.node("this"));
            }
        }
        sources.addAll(scope.list("tables"));
        return sources;
    }

    /** INSERT 의 열 목록 — 쓰는 테이블(MERGE 가지면 MERGE 의 대상)의 semantic column 이름을 물리 컬럼으로. */
    private static void substituteInsertColumns(Insert insert, Map<String, TableInfo> semanticTables,
                                                DeclaredNames declared, SqlRewrite rewrite, List<Applied> applied,
                                                Set<String> recorded) {
        Expression target = insert.parent() instanceof When when && when.parent() instanceof Merge merge
                ? merge.node("this") : insert.node("this");
        if (!(target instanceof Table table) || table.identifier() == null) {
            return;
        }
        String semanticTable = semanticTableOfTable(semanticTables, table, declared);
        if (semanticTable == null) {
            return;
        }
        TableInfo info = semanticTables.get(semanticTable);
        for (Expression column : insert.list("columns")) {
            if (column instanceof Identifier written && written.hasSpan()) {
                String realColumn = realColumnOf(info, written);
                if (realColumn != null && !realColumn.equals(written.name())) {
                    rewrite.replace(written, realColumn);
                    record(applied, recorded, "COLUMN", written.name(), realColumn, semanticTable);
                }
            }
        }
    }

    /**
     * FROM·JOIN 에 세운 소스 하나가 컬럼 이름에 주는 답. {@code semanticTable} 이면 그 테이블이다. 아니면 문장이 정의한 소스(CTE·파생
     * 테이블)일 수 있고, 그 안쪽이 읽는 semantic table 들({@code through})과 안쪽 SELECT 가 지은 별칭({@code aliases})을 든다 — 안쪽은
     * 별칭을 달지 않으므로 바깥이 semantic 이름으로 부르면 그 물리 컬럼으로 바꿔야 찾힌다. 둘 다 아니면(Semantic Layer 밖의 테이블)
     * 무엇이든 가질 수 있다.
     */
    private record Binding(String semanticTable, Set<String> through, Set<String> aliases) {

        static final Binding OPAQUE = new Binding(null, Set.of(), Set.of());

        boolean isTable() {
            return semanticTable != null;
        }
    }

    private static Map<String, Binding> boundTables(Select select, Map<String, TableInfo> semanticTables,
                                                    DeclaredNames declared, Map<String, Expression> cteBodies) {
        List<Expression> sources = new ArrayList<>();
        if (select.from() != null && select.from().node("this") != null) {
            sources.add(select.from().node("this"));
        }
        for (Expression join : select.joins()) {
            if (join.node("this") != null) {
                sources.add(join.node("this"));
            }
        }
        return bound(sources, semanticTables, declared, cteBodies);
    }

    private static Map<String, Binding> bound(List<Expression> sources, Map<String, TableInfo> semanticTables,
                                              DeclaredNames declared, Map<String, Expression> cteBodies) {
        Map<String, Binding> out = new LinkedHashMap<>();
        for (Expression source : sources) {
            String key;
            Binding binding = Binding.OPAQUE;
            if (source instanceof Table table) {
                key = table.aliasOrName();
                String semanticTable = table.identifier() == null ? null
                        : semanticTableOfTable(semanticTables, table, declared);
                Expression cte = semanticTable == null && table.node("db") == null && table.name() != null
                        ? cteBodies.get(table.name().toLowerCase(Locale.ROOT)) : null;
                if (semanticTable != null) {
                    binding = new Binding(semanticTable, Set.of(), Set.of());
                } else if (cte != null) {
                    binding = definedSource(cte, semanticTables, declared, cteBodies);
                }
            } else {
                key = source.node("alias") instanceof TableAlias alias
                        && alias.node("this") instanceof Identifier identifier ? identifier.name() : null;
                if (source instanceof Subquery subquery) {
                    binding = definedSource(subquery, semanticTables, declared, cteBodies);
                }
            }
            out.put(key == null ? "\u0000" + out.size() : key.toLowerCase(Locale.ROOT), binding);
        }
        return out;
    }

    private static Binding definedSource(Expression body, Map<String, TableInfo> semanticTables, DeclaredNames declared,
                                         Map<String, Expression> cteBodies) {
        Set<String> through = new LinkedHashSet<>();
        tablesRead(body, semanticTables, declared, cteBodies, through, new HashSet<>());
        Set<String> aliases = new HashSet<>();
        Expression inner = body;
        while (inner instanceof Subquery) {
            inner = inner.node("this");
        }
        if (inner instanceof Select select) {
            for (Expression projection : select.projections()) {
                if (projection instanceof Alias alias && alias.node("alias") instanceof Identifier id && id.name() != null) {
                    aliases.add(id.name().toLowerCase(Locale.ROOT));
                }
            }
        }
        return new Binding(null, through, aliases);
    }

    private static void tablesRead(Expression body, Map<String, TableInfo> semanticTables, DeclaredNames declared,
                                   Map<String, Expression> cteBodies, Set<String> into, Set<String> visited) {
        for (Table table : body.findAll(Table.class)) {
            if (table.identifier() == null) {
                continue;
            }
            String semanticTable = semanticTableOfTable(semanticTables, table, declared);
            if (semanticTable != null) {
                into.add(semanticTable);
                continue;
            }
            String name = table.name() == null ? null : table.name().toLowerCase(Locale.ROOT);
            Expression cte = table.node("db") == null && name != null ? cteBodies.get(name) : null;
            if (cte != null && visited.add(name)) {
                tablesRead(cte, semanticTables, declared, cteBodies, into, visited);
            }
        }
    }

    /** 질의가 스스로 지은 테이블 이름 — 테이블·파생 별칭과 CTE 이름. {@code names} 는 소문자. */
    private record DeclaredNames(Set<String> names, Dialect dialect) {

        boolean contains(String name) {
            return names.contains(name.toLowerCase(Locale.ROOT));
        }

        /**
         * 테이블 자리의 이름이 문장이 정의한 소스를 가리키는가 — 그 자리에서 보이는 CTE, 또는 쓰기 대상이 부르는 FROM 의 별칭
         * ({@code UPDATE o … FROM orders o}). 아니면 같은 이름의 별칭·CTE 가 문장에 있어도 DB 는 테이블을 읽는다.
         */
        boolean definesSourceOf(Table table) {
            if (table.identifier() == null || table.name() == null || table.node("db") != null
                    || !contains(table.name())) {
                return false;
            }
            Expression statement = writtenBy(table);
            // CTE 를 거쳐 쓰는 방언은 T-SQL 뿐이다 — 다른 방언의 쓰기 대상은 언제나 테이블이다.
            if ((statement == null || "tsql".equals(dialect.token()))
                    && AstNodes.visibleCte(table, dialect) != null) {
                return true;
            }
            return statement != null && !(statement instanceof Insert) && table.aliasName() == null
                    && writeSources(statement).stream().anyMatch(source -> source != table
                            && table.name().equalsIgnoreCase(AstNodes.aliasName(source.node("alias"))));
        }

        /** 이 테이블이 쓰기 대상이면 그 문장, 읽는 자리면 {@code null}. */
        private static Expression writtenBy(Table table) {
            Expression parent = table.parent();
            boolean writes = parent instanceof Insert || parent instanceof Update || parent instanceof Delete
                    || parent instanceof Merge;
            return writes && (parent.node("this") == table
                    || parent.list("tables").stream().anyMatch(target -> target == table)) ? parent : null;
        }
    }

    private static DeclaredNames declaredNames(Expression parsed, Dialect dialect) {
        Set<String> names = new HashSet<>();
        for (TableAlias alias : parsed.findAll(TableAlias.class)) {
            if (alias.node("this") instanceof Identifier identifier && identifier.name() != null) {
                names.add(identifier.name().toLowerCase(Locale.ROOT));
            }
        }
        return new DeclaredNames(names, dialect);
    }

    /**
     * 테이블·한정자 자리의 이름에 해당하는 semantic table. 없으면 {@code null}.
     *
     * <p>함정: 질의가 지은 이름(별칭·CTE)과 접어서 같으면 접어 찾지 않는다 — {@code FROM Orders AS orders}
     * 의 {@code orders.amount} 를 semantic table 로 보면 한정자를 물리 이름으로 바꿔 별칭이 끊기고, CTE
     * {@code orders} 를 semantic table 로 보면 다른 테이블을 읽는다.
     */
    private static String semanticTableOf(Map<String, TableInfo> semanticTables, Identifier written,
                                          DeclaredNames declared) {
        String byName = tableByName(semanticTables, written, declared);
        if (byName != null || written.name() == null || declared.contains(written.name())) {
            return byName;
        }
        return tableByPhysical(semanticTables, written);
    }

    private static String tableByName(Map<String, TableInfo> semanticTables, Identifier written, DeclaredNames declared) {
        if (written.name() == null) {
            return null;
        }
        if (semanticTables.containsKey(written.name())) {
            return written.name();
        }
        if (declared.contains(written.name())) {
            return null;
        }
        return matchName(semanticTables.keySet(), written);
    }

    /**
     * schema 없이 쓴 물리 테이블 이름의 semantic table — 하나로 정해질 때만({@link #onePhysical}). 한 소스 안의 둘 가운데 기본
     * schema 에 하나가 없으면 {@link #ambiguousTable} 이 이미 거부했다.
     */
    private static String tableByPhysical(Map<String, TableInfo> semanticTables, Identifier written) {
        List<String> matches = new ArrayList<>();
        for (Map.Entry<String, TableInfo> entry : semanticTables.entrySet()) {
            if (physicalMatches(entry.getValue(), written)) {
                matches.add(entry.getKey());
            }
        }
        return onePhysical(semanticTables, matches);
    }

    /**
     * 같은 물리 이름의 semantic table 들 가운데 하나 — 하나뿐이거나, 한 소스 안에서 그 소스의 기본 schema 에 있는 것이 하나뿐일 때(DB 가
     * schema 없는 이름을 기본 schema 에서 찾는 것과 같다). 소스가 갈리면 고르지 않는다: 어느 소스인지는 소스 판정이 정하고, 정한 소스가
     * 있으면 그 소스의 semantic table 만으로 다시 푼다(sourceId 를 받는 {@link #apply}).
     */
    private static String onePhysical(Map<String, TableInfo> semanticTables, List<String> matches) {
        if (matches.size() == 1) {
            return matches.get(0);
        }
        if (matches.isEmpty() || matches.stream().map(key -> String.valueOf(semanticTables.get(key).sourceId()))
                .distinct().count() > 1) {
            return null;
        }
        List<String> inSchema = matches.stream().filter(key -> semanticTables.get(key).inSourceSchema()).toList();
        return inSchema.size() == 1 ? inSchema.get(0) : null;
    }

    /**
     * 테이블 자리의 semantic table. schema 를 붙여 쓴 물리 이름이면 그 schema 의 semantic table 이 이름 매칭보다 먼저다 — 같은 소스에
     * 이름이 같은 테이블이 schema 마다 있으면 {@code s2.orders} 의 {@code orders} 가 s1 쪽 semantic table 의 논리 이름과도 같을
     * 수 있고, 그쪽으로 풀면 s2 테이블에 s1 semantic table 의 컬럼 이름이 입혀진다.
     */
    private static String semanticTableOfTable(Map<String, TableInfo> semanticTables, Table table,
                                               DeclaredNames declared) {
        String schema = table.node("db") instanceof Identifier db ? db.name() : null;
        String name = table.name();
        if (schema != null && name != null) {
            String found = tableInSchema(semanticTables, schema, name);
            if (found != null) {
                return found;
            }
            // 다른 schema 의 같은 이름은 다른 테이블이다 — 물리 이름으로 이어 붙이지 않는다.
            return tableByName(semanticTables, table.identifier(), declared);
        }
        String semanticTable = semanticTableOf(semanticTables, table.identifier(), declared);
        if (semanticTable != null || name == null || !declared.contains(name) || declared.definesSourceOf(table)) {
            return semanticTable;
        }
        // 별칭·CTE 와 이름이 같아도 이 자리가 읽는 것은 물리 테이블이다. 접어서만 같은 이름은 문장이 지은 이름으로 둔다(SL-I2 4행).
        String physical = tableByPhysical(semanticTables, table.identifier());
        return physical != null && semanticTables.get(physical).realTable().equals(name) ? physical : null;
    }

    /** 그 schema(또는 database)의 그 물리 이름을 가진 semantic table — 하나로 정해질 때만. */
    private static String tableInSchema(Map<String, TableInfo> semanticTables, String schema, String name) {
        String found = null;
        for (Map.Entry<String, TableInfo> entry : semanticTables.entrySet()) {
            TableInfo info = entry.getValue();
            if (info.realTable().equalsIgnoreCase(name)
                    && (schema.equalsIgnoreCase(info.schemaName()) || schema.equalsIgnoreCase(info.database()))) {
                if (found != null) {
                    return null;
                }
                found = entry.getKey();
            }
        }
        return found;
    }

    private static void substituteTable(Table table, Map<String, TableInfo> semanticTables, DeclaredNames declared,
                                        Dialect dialect, SqlRewrite rewrite, List<Applied> applied,
                                        Set<String> recorded) {
        Identifier identifier = table.identifier();
        if (identifier == null || !identifier.hasSpan()) {
            return;
        }
        TableInfo info = semanticTables.get(semanticTableOfTable(semanticTables, table, declared));
        if (info == null) {
            return;
        }
        Reference reference = qualifyTable(table, info, dialect, rewrite);
        if (reference != null) {
            record(applied, recorded, "TABLE", reference.from(), reference.to(), null);
        }
    }

    private static void substituteColumn(String sql, Column column, Map<String, TableInfo> semanticTables,
                                         DeclaredNames declared, Map<Expression, Map<String, Binding>> bindings,
                                         Dialect dialect, SqlRewrite rewrite, List<Applied> applied,
                                         Set<String> recorded) {
        String name = column.name();
        if (name == null || column.identifier() == null || !column.identifier().hasSpan()) {
            return;
        }
        Identifier qualifier = column.node("table") instanceof Identifier node ? node : null;
        // ORDER BY 의 단독 키가 같은 SELECT 의 별칭이면 그 이름은 별칭이다 — 물리 컬럼으로 바꾸면 별칭의 식(NVL·CASE·집계)이 아니라
        // 원래 컬럼으로 정렬해, 상위 N 행이 오류 없이 바뀐다.
        if (AstNodes.namesOrderByAlias(column)) {
            return;
        }
        Update assignment = qualifier == null ? assignmentOf(column) : null;
        String semanticTableName = qualifier != null
                ? tableOfQualifier(column, qualifier, semanticTables, declared, bindings, dialect)
                : assignment != null
                ? writtenTable(assignment, semanticTables, declared)
                : tableOfBareColumn(column, semanticTables, bindings);
        if (semanticTableName == null) {
            return;
        }
        boolean qualifierIsTableName = qualifier != null
                && semanticTableName.equals(semanticTableOf(semanticTables, qualifier, declared));
        String realColumn = replaceColumn(column, qualifier, qualifierIsTableName, semanticTableName, semanticTables,
                rewrite, applied, recorded);
        // 결과 헤더는 쓴 이름이다 — semantic 이름으로 쓴 bare 컬럼은 물리 컬럼 뒤에 그 이름을 별칭으로 단다.
        if (realColumn != null && !realColumn.equalsIgnoreCase(name) && isBareOutputColumn(column)
                && dialect.aliasesPlainColumns()) {
            rewrite.insertAfter(column, " AS " + sql.substring(column.identifier().start(),
                    column.identifier().end()));
        }
    }

    /** 컬럼이 SET 의 왼쪽이면 그 UPDATE(MERGE 가지 포함), 아니면 null. */
    private static Update assignmentOf(Column column) {
        if (!(column.parent() instanceof EQ assignment) || assignment.node("this") != column
                || !(assignment.parent() instanceof Update update)
                || update.list("expressions").stream().noneMatch(item -> item == assignment)) {
            return null;
        }
        return update;
    }

    /**
     * SET 의 왼쪽은 쓰는 테이블(MERGE 가지면 MERGE 의 대상)의 컬럼이다 — FROM·USING 이 읽는 같은 이름의 컬럼과 겨루지 않는다.
     * <p>함정: 쓰는 테이블이 Semantic Layer 에 없어 null 이어도 읽는 테이블로 넘어가면 안 된다 — 다른 테이블의 물리 컬럼으로 바뀐다.
     */
    private static String writtenTable(Update update, Map<String, TableInfo> semanticTables, DeclaredNames declared) {
        Expression target = update.parent() instanceof When when && when.parent() instanceof Merge merge
                ? merge.node("this") : update.node("this");
        return target instanceof Table table && table.identifier() != null
                ? semanticTableOfTable(semanticTables, table, declared) : null;
    }

    /**
     * 컬럼을 물리 컬럼으로 바꾸고, 한정자가 semantic table 이름(또는 표기만 다른 물리 이름)이면 실테이블로 바꾼다 — 안 바꾸면 실행문에서 못 찾는다.
     * 두 재작성 경로가 함께 쓰는 꼬리라 여기 한 곳에만 둔다. {@code qualifierIsTableName} 이 참이면 {@code qualifier} 는 null 이 아니어야 한다.
     *
     * @return 컬럼을 바꿨으면 그 물리 컬럼, 아니면 {@code null}
     */
    private static String replaceColumn(Column column, Identifier qualifier, boolean qualifierIsTableName,
                                        String semanticTableName, Map<String, TableInfo> semanticTables,
                                        SqlRewrite rewrite, List<Applied> applied, Set<String> recorded) {
        String name = column.name();
        TableInfo info = semanticTables.get(semanticTableName);
        String realColumn = realColumnOf(info, column.identifier());
        boolean replaced = realColumn != null && !realColumn.equals(name);
        if (replaced) {
            rewrite.replace(column.identifier(), realColumn);
            record(applied, recorded, "COLUMN", name, realColumn, semanticTableName);
        }
        if (qualifierIsTableName && qualifier.hasSpan() && !info.realTable().equals(qualifier.name())) {
            rewrite.replace(qualifier, info.realTable());
        }
        return replaced ? realColumn : null;
    }

    /**
     * 한정자가 가리키는 semantic table. 그 컬럼이 속한 SELECT 부터 바깥으로(상관 참조) FROM·JOIN 이 세운 이름을 찾는다. 그 이름이 문장이
     * 정의한 소스면 그 안쪽이 읽는 semantic table 중 그 컬럼을 가진 하나다. 어디에도 없으면 한정자를 semantic table 이름·물리 테이블 이름으로 읽는다.
     */
    private static String tableOfQualifier(Column column, Identifier qualifier, Map<String, TableInfo> semanticTables,
                                           DeclaredNames declared, Map<Expression, Map<String, Binding>> bindings,
                                           Dialect dialect) {
        String key = qualifier.name() == null ? null : qualifier.name().toLowerCase(Locale.ROOT);
        for (Expression at = scopeOf(column); at != null && key != null; at = scopeOf(at)) {
            Binding binding = bindings.getOrDefault(at, Map.of()).get(key);
            if (binding != null) {
                if (binding.isTable()) {
                    return binding.semanticTable();
                }
                Set<String> holders = holders(List.of(binding), semanticTables, column.name());
                return holders.size() == 1 ? holders.iterator().next() : null;
            }
        }
        // SOQL 의 Account.Name 은 관계 경로다 — 같은 이름의 semantic table 로 읽어 고치면 관계 이름이 객체 이름으로 바뀐다.
        if (dialect.relationshipPaths()) {
            return null;
        }
        return semanticTableOf(semanticTables, qualifier, declared);
    }

    /**
     * 한정자 없는 컬럼의 semantic table — 그 컬럼이 속한 SELECT 의 FROM·JOIN 이 읽는 semantic table 중 그 이름을 가진 것이 <b>하나뿐</b>일 때만.
     * 이름은 글자 그대로만 맞춘다(SL-I2). 그 블록의 소스가 전부 semantic table 인데 아무도 안 가지면 바깥 블록으로 간다(상관 참조).
     *
     * <p>함정: 이름만 보고 아무 semantic table 에서나 고르면 안 된다 — 문장이 읽지도 않는 테이블의 물리 컬럼으로 바뀐다.
     */
    private static String tableOfBareColumn(Column column, Map<String, TableInfo> semanticTables,
                                            Map<Expression, Map<String, Binding>> bindings) {
        String name = column.name();
        for (Expression at = scopeOf(column); at != null; at = scopeOf(at)) {
            Map<String, Binding> sources = bindings.getOrDefault(at, Map.of());
            if (sources.isEmpty()) {
                continue;
            }
            Set<String> holders = holders(sources.values(), semanticTables, name);
            if (holders.size() == 1) {
                return holders.iterator().next();
            }
            if (!holders.isEmpty() || sources.values().stream().anyMatch(binding -> !binding.isTable())) {
                return null;
            }
        }
        return null;
    }

    /** 그 이름을 가진 semantic table 들. 문장이 정의한 소스가 그 이름을 별칭으로 지었으면 답이 그 소스라 아무도 아니다. */
    private static Set<String> holders(Collection<Binding> bindings, Map<String, TableInfo> semanticTables,
                                       String name) {
        Set<String> holders = new LinkedHashSet<>();
        for (Binding binding : bindings) {
            if (binding.isTable()) {
                if (hasColumn(semanticTables.get(binding.semanticTable()), name)) {
                    holders.add(binding.semanticTable());
                }
                continue;
            }
            if (binding.aliases().contains(name.toLowerCase(Locale.ROOT))) {
                return Set.of();
            }
            for (String semanticTable : binding.through()) {
                if (hasColumn(semanticTables.get(semanticTable), name)) {
                    holders.add(semanticTable);
                }
            }
        }
        return holders;
    }

    private static boolean hasColumn(TableInfo info, String name) {
        return info != null && (info.elements().containsKey(name) || info.elements().containsValue(name)
                || info.inactiveColumns().contains(name));
    }

    /**
     * 최종 결과의 SELECT 목록에 별칭 없이 놓인 컬럼인가.
     *
     * <p>함정: 서브쿼리·CTE 안쪽은 별칭을 달지 않는다 — 바깥 SELECT 가 그 컬럼을 semantic column 이름으로 써도 같은 규칙으로
     * 물리 이름으로 바뀌므로, 안쪽 헤더가 semantic column 이름이 되면 바깥의 치환이 그 헤더를 못 찾는다.
     */
    private static boolean isBareOutputColumn(Column column) {
        if (!(column.parent() instanceof Select)) {
            return false;
        }
        for (Expression at = column.parent(); at != null; at = at.parent()) {
            if (at instanceof Subquery || at instanceof CTE || at instanceof With) {
                return false;
            }
            if (at instanceof Select && at != column.parent()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 쓰인 컬럼에 대응하는 물리 컬럼. 이미 그 semantic table 의 물리 컬럼이면 {@code null} — 바꾸지 않는다.
     */
    private static String realColumnOf(TableInfo info, Identifier written) {
        // semantic column 축은 물리 컬럼이 먼저다 — 물리 이름으로 저장된 SQL 이 다른 semantic column 의 논리 이름에 가로채이면 안 된다.
        // 접어서만 물리 컬럼과 같으면 그 저장된 표기로 맞춘다 — 감싸지 않은 semantic column 도 같다.
        // 질의 표면에서 내려간 열의 물리 이름도 그 열이다 — 다른 semantic column 의 semantic 이름으로 바꾸지 않는다(SL-A1).
        Set<String> physicalColumns = new HashSet<>(info.elements().values());
        physicalColumns.addAll(info.inactiveColumns());
        String physical = matchName(physicalColumns, written);
        if (physical != null) {
            return physical.equals(written.name()) || !info.elements().containsValue(physical) ? null : physical;
        }
        return info.elements().get(matchName(info.elements().keySet(), written));
    }

    /** 없거나 하나로 정할 수 없으면 {@code null}. */
    private static String matchName(Set<String> names, Identifier written) {
        String name = written.name();
        if (name == null) {
            return null;
        }
        if (names.contains(name)) {
            return name;
        }
        // 인용하지 않은 식별자는 DB 가 대소문자를 접는다 — 소스 판정(SqlTableResolver)도 접어서
        // 같은 semantic table 로 잡으므로, 여기서 글자 그대로만 찾으면 실행 소스는 맞는데 이름이 안 바뀐다.
        // 인용한 식별자는 대소문자가 이름의 일부라 접지 않는다.
        if (written.quoted()) {
            return null;
        }
        // 접어서 둘 이상 걸리면 어느 쪽인지 정할 수 없다 — 고르지 않는다.
        String found = null;
        for (String candidate : names) {
            if (candidate.equalsIgnoreCase(name)) {
                if (found != null) {
                    return null;
                }
                found = candidate;
            }
        }
        return found;
    }

    /**
     * 테이블 이름을 실이름으로 바꾸고 스키마·데이터베이스 접두를 <b>앞에 끼운다</b>.
     *
     * <p>접두 규칙은 방언이 가른다: MySQL 은 database 만, Oracle 은 schema 만(database 는 접속
     * 문자열이 든다), 나머지는 {@code database.schema.table} 3 단이다. BigQuery 는 모든 조각을
     * 백틱으로 감싼다.
     *
     * <p>이미 접두가 붙어 있으면 덮지 않는다 — 두 번 부르면 접두가 두 겹이 된다.
     *
     * @return 원문의 참조 표기와 바뀐 뒤의 표기. 바뀐 것이 없으면 {@code null}
     */
    private static Reference qualifyTable(Table table, TableInfo info, Dialect dialect,
                                          SqlRewrite rewrite) {
        boolean bigQuery = "bigquery".equals(dialect.token());
        Identifier name = table.identifier();
        boolean renamed = !info.realTable().equals(name.name());
        List<String> prefix = prefix(table, info, dialect);
        List<Identifier> shared = table.qualifiersInNameToken();
        if (!shared.isEmpty()) {
            return qualifyPathToken(name, shared, prefix, info, dialect, rewrite);
        }
        String rendered = bigQuery ? "`" + info.realTable() + "`" : info.realTable();
        if (renamed || bigQuery) {
            rewrite.replace(name, rendered);
        }

        Identifier schema = table.node("db") instanceof Identifier node ? node : null;
        boolean hasDb = schema != null;
        if (!prefix.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (String part : prefix) {
                parts.add(bigQuery ? "`" + part + "`" : part);
            }
            // 문장이 schema 를 이미 적었으면 남은 접두는 database 하나이고 그 자리는 schema 앞이다 —
            // 테이블 이름 앞에 넣으면 schema.database.table 로 뒤집힌다.
            rewrite.insertBefore(hasDb ? schema : name, String.join(".", parts) + ".");
        }
        if (!renamed && prefix.isEmpty() && !bigQuery) {
            return null;
        }
        List<String> full = new ArrayList<>();
        for (String part : prefix) {
            full.add(bigQuery ? "`" + part + "`" : part);
        }
        // schema 앞에 끼운 접두는 테이블 이름만 바꿔서는 재현되지 않는다 — 원문 쪽도 schema 까지 잡아야
        // 원문 + 목록 = 실행문 이 선다.
        boolean spansSchema = hasDb && !prefix.isEmpty();
        if (spansSchema) {
            full.add(schema.name());
        }
        full.add(rendered);
        String from = spansSchema ? schema.name() + "." + table.name() : table.name();
        return new Reference(from, String.join(".", full));
    }

    /**
     * bigquery {@code `d.t`} 처럼 한정자와 이름이 한 백틱 토큰이면 그 토큰을 통째로 다시 쓴다 — 이름의 span 이 한정자까지
     * 덮어 이름만 바꾸면 한정자가 사라지고, 접두를 끼울 schema 자리도 토큰 안이라 따로 잡을 수 없다. 접두가 남았다면
     * 토큰의 맨 앞 한정자보다 앞자리다({@link #prefix} 는 이미 적힌 칸을 채우지 않는다).
     */
    private static Reference qualifyPathToken(Identifier name, List<Identifier> shared, List<String> prefix,
                                              TableInfo info, Dialect dialect, SqlRewrite rewrite) {
        List<String> written = new ArrayList<>();
        for (Identifier part : shared) {
            written.add(part.name());
        }
        List<String> path = new ArrayList<>(prefix);
        path.addAll(written);
        path.add(info.realTable());
        written.add(name.name());
        String from = Identifier.of(String.join(".", written), true).sql(dialect);
        String to = Identifier.of(String.join(".", path), true).sql(dialect);
        rewrite.replace(name, to);
        return new Reference(from, to);
    }

    /** 원문이 비워 둔 칸에 채울 database·schema 접두, 왼쪽부터. */
    private static List<String> prefix(Table table, TableInfo info, Dialect dialect) {
        List<String> prefix = new ArrayList<>();
        boolean hasDb = table.node("db") instanceof Identifier;
        boolean hasCatalog = table.node("catalog") != null;
        if ("mysql".equals(dialect.token())) {
            if (info.database() != null && !hasDb) {
                prefix.add(info.database());
            }
        } else if ("oracle".equals(dialect.token())) {
            if (info.schemaName() != null && !hasDb) {
                prefix.add(info.schemaName());
            }
        } else {
            if (info.database() != null && !hasCatalog) {
                prefix.add(info.database());
            }
            if (info.schemaName() != null && !hasDb) {
                prefix.add(info.schemaName());
            }
        }
        return prefix;
    }

    // -- manifest 읽기 --------------------------------------------------

    /** 그 소스의 semantic table 만. 소스를 안 밝힌 semantic table 은 남기고, {@code sourceId} 가 null 이면 전부다. */
    private static Map<String, TableInfo> semanticTablesOf(Map<String, Object> manifest, Object sourceId) {
        Map<String, TableInfo> semanticTables = semanticTables(manifest);
        if (sourceId != null) {
            semanticTables.values().removeIf(info -> info.sourceId() != null
                    && !String.valueOf(info.sourceId()).equals(String.valueOf(sourceId)));
        }
        return semanticTables;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, TableInfo> semanticTables(Map<String, Object> manifest) {
        Map<String, TableInfo> semanticTables = new LinkedHashMap<>();
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> list)) {
            return semanticTables;
        }
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> semanticTable = (Map<String, Object>) raw;
            String name = text(semanticTable.get("name"));
            if (name == null || name.isBlank()) {
                continue;
            }
            Map<String, Object> relation = semanticTable.get("node_relation") instanceof Map<?, ?> nr
                    ? (Map<String, Object>) nr : Map.of();
            String realTable = text(relation.get("alias"));
            Map<String, String> elements = new LinkedHashMap<>();
            for (Map<String, Object> element : ManifestColumns.active(semanticTable)) {
                String semanticColumnName = text(element.get("name"));
                if (semanticColumnName != null && !semanticColumnName.isBlank()) {
                    String column = text(element.get("column"));
                    elements.put(semanticColumnName, column != null ? column : semanticColumnName);
                }
            }
            Set<String> inactiveColumns = new LinkedHashSet<>();
            for (Map<String, Object> element : ManifestColumns.inactive(semanticTable)) {
                String column = Strings.blankToNull(text(element.get("column")));
                String fallback = Strings.blankToNull(text(element.get("name")));
                if (column != null || fallback != null) {
                    inactiveColumns.add(column != null ? column : fallback);
                }
            }
            semanticTables.put(name, new TableInfo(
                    realTable != null && !realTable.isBlank() ? realTable : name,
                    Strings.blankToNull(text(relation.get("schema_name"))),
                    Strings.blankToNull(text(relation.get("database"))),
                    semanticTable.get("universe_source_id"),
                    Strings.blankToNull(text(semanticTable.get("source_schema"))),
                    elements, inactiveColumns));
        }
        return semanticTables;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ExpressionExpansion.Entry> expressions(Map<String, Object> manifest) {
        Map<String, ExpressionExpansion.Entry> expressions = new LinkedHashMap<>();
        if (manifest == null || !(manifest.get("expressions") instanceof List<?> list)) {
            return expressions;
        }
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> expression = (Map<String, Object>) raw;
            String name = text(expression.get("name"));
            String body = text(expression.get("expr"));
            if (name != null && !name.isBlank() && body != null && !body.isBlank()) {
                expressions.merge(name.toLowerCase(Locale.ROOT), new ExpressionExpansion.Entry(name, body,
                        Boolean.TRUE.equals(expression.get("referenceable"))), (earlier, later) -> earlier.withNamesake(name));
            }
        }
        return expressions;
    }

    /** 실제로 <b>바뀐 것</b>만 담는다 — 등록 목록이 아니다. 같은 치환은 한 번만. */
    private static void record(List<Applied> applied, Set<String> recorded,
                               String kind, String from, String to, String target) {
        if (from == null || from.isBlank() || to == null || to.isBlank()) {
            return;
        }
        if (recorded.add(kind + "\t" + from + "\t" + to + "\t" + target)) {
            applied.add(new Applied(kind, from, to, target));
        }
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    /** 치환 결과를 다시 읽는다 — 다음 단계는 <b>실행될 문장</b>을 기준으로 봐야 한다. */
    public static Expression reparse(String sql, Dialect dialect) {
        try {
            return SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            // 파서 메시지는 문장의 토큰(조건 값일 수 있다)을 되풀이한다 — 종류와 길이만 남긴다.
            log.warn("치환된 SQL 을 다시 읽지 못했다 — 원문 기준으로 진행한다: {} (sqlLength={})",
                    e.getClass().getSimpleName(), sql == null ? 0 : sql.length());
            return null;
        }
    }
}
