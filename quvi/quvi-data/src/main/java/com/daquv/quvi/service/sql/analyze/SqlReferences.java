package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.DataType;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * SQL 이 참조하는 테이블·컬럼 — 이름 해소를 거친다.
 *
 * <p><b>실테이블 소스만 뽑는다.</b> CTE·파생 테이블의 별칭과 그 projection 컬럼은 질의 안에서만
 * 사는 이름이라 참조가 아니다. 그런데 파싱만으로는 {@code FROM r} 이 CTE 인지 실테이블인지
 * 구분할 수 없다 — 그 구분이 이름 해소의 일이고, 그래서 여기가 {@link Scope} 위에 앉는다.
 *
 * <p><b>한정자 해소는 3 단계다</b>:
 * <ol>
 *   <li>scope chain(현재 → 조상)에서 실테이블에 걸리면 <b>실명으로 치환</b>한다.
 *       CTE·파생에 걸리면 projection 참조라 제외한다.</li>
 *   <li>chain 전체에서 못 찾았는데 manifest 의 semantic table 이름·테이블명과 대소문자 무시로 맞으면 <b>그대로 둔다</b> —
 *       조각이 바깥 테이블을 실명으로 참조하는 관례라, 카탈로그 검증 대상으로 남긴다.</li>
 *   <li>chain 에도 없고 semantic table 도 아니면 <b>소비 질의의 별칭</b>으로 보고 한정자를 떼어
 *       {@code freeQualifier} 로 강등한다 — 그러지 않으면 존재하지 않는 테이블 이름이 참조
 *       목록에 올라 등록이 막힌다.</li>
 * </ol>
 *
 * <p>이름 해소가 안 되면(질의가 아닌 입력) AST 훑기로 물러난다 — 그 경우 CTE 를 못 거른다.
 */
@Slf4j
public final class SqlReferences {

    private SqlReferences() {
    }

    /**
     * 테이블 자리에 적힌 이름.
     *
     * @param schema 붙여 쓴 schema(그 자리에 database 를 쓰는 방언이면 database). 쓰지 않았으면 {@code null}
     */
    public record TableName(String schema, String name) {
        static TableName of(Table table) {
            return new TableName(table.node("db") instanceof Identifier db ? db.name() : null, table.name());
        }
    }

    /**
     * @param table          한정자를 해소한 소속. 모르면 {@code null}
     * @param freeQualifier  강등된 원래 한정자 — 소비 질의의 별칭이라 이 SQL 안에 실체가 없다
     * @param schema         {@code table} 에 붙여 쓴 schema. 쓰지 않았거나 소속을 모르면 {@code null}
     */
    public record ColumnRef(String table, String column, String freeQualifier, String schema) {
        public ColumnRef(String table, String column, String freeQualifier) {
            this(table, column, freeQualifier, null);
        }
    }

    /**
     * 한정자 없이 쓴 column 과 그것을 쓴 scope 가 읽는 실테이블 — 소속 후보다. 문장 전체가 아니라 그 scope 의 것이라
     * 조인·CTE·서브쿼리마다 후보가 갈린다. 후보 중 무엇이 그 이름을 가졌는지는 스키마를 아는 쪽이 가린다.
     */
    public record UnqualifiedColumn(String column, List<TableName> tables) {
        public UnqualifiedColumn {
            tables = tables == null ? List.of() : List.copyOf(tables);
        }
    }

    /**
     * @param tables       schema 를 뗀 이름
     * @param unqualified  이름 해소 경로에서만 찬다 — 폴백(AST 훑기)은 scope 를 몰라 비어 있다
     * @param writtenTables {@code tables} 를 적힌 schema 와 함께 — schema 만 다른 같은 이름이 여기서는 따로다
     */
    public record References(List<ColumnRef> columns, List<String> tables, List<String> bareNames,
                             List<UnqualifiedColumn> unqualified, List<TableName> writtenTables) {
        public References(List<ColumnRef> columns, List<String> tables, List<String> bareNames,
                          List<UnqualifiedColumn> unqualified) {
            this(columns, tables, bareNames, unqualified,
                    tables == null ? null : tables.stream().map(t -> new TableName(null, t)).toList());
        }

        public References {
            columns = columns == null ? List.of() : List.copyOf(columns);
            tables = tables == null ? List.of() : List.copyOf(tables);
            bareNames = bareNames == null ? List.of() : List.copyOf(bareNames);
            unqualified = unqualified == null ? List.of() : List.copyOf(unqualified);
            writtenTables = writtenTables == null ? List.of() : List.copyOf(writtenTables);
        }

        /**
         * 소속 → 컬럼. 한정자 없는 컬럼은 참조 테이블이 하나뿐일 때 그 테이블 것으로 친다 — agent 가 흔히 쓰는
         * 단일 테이블 질의({@code SELECT SUM(free_cnt) FROM visit})가 여기서 빈 맵이 되면 LABEL 이 열의 뜻을 못 받는다.
         * 테이블이 여럿이면 여기서는 소속을 가릴 근거가 없어 뺀다 — semantic table 의 column 으로 가리는 것은
         * {@code FirstPassNames} 가 {@link #unqualified} 로 하고, 가린 것은 한정된 column 으로 싣는다.
         */
        public Map<String, List<String>> columnsByTable() {
            String only = tables.size() == 1 ? tables.get(0) : null;
            Map<String, List<String>> byTable = new LinkedHashMap<>();
            for (ColumnRef c : columns) {
                if (c.column() == null) {
                    continue;
                }
                String table = c.table() != null ? c.table() : c.freeQualifier() == null ? only : null;
                if (table == null) {
                    continue;
                }
                List<String> list = byTable.computeIfAbsent(table, k -> new ArrayList<>());
                if (!list.contains(c.column())) {
                    list.add(c.column());
                }
            }
            return byTable;
        }
    }

    public static References extract(Expression parsed, Dialect dialect, Map<String, Object> manifest) {
        List<ColumnRef> columns = new ArrayList<>();
        Set<TableName> tables = new LinkedHashSet<>();
        Set<String> columnKeys = new LinkedHashSet<>();
        Set<UnqualifiedColumn> unqualified = new LinkedHashSet<>();
        Set<Identifier> bound = Collections.newSetFromMap(new IdentityHashMap<>());

        Scope rootScope = ScopeBuilder.build(parsed, dialect).orElse(null);
        if (rootScope != null) {
            fromScopes(rootScope, dialect, manifest, columns, tables, columnKeys, unqualified);
            markBound(parsed, bound);
        } else {
            // 폴백은 결과 품질이 떨어지는 degrade 다 — 조용히 넘기지 않는다.
            // SQL 원문은 싣지 않는다: 리터럴에 데이터 값이 들어 있어 WARN 로그로 새어 나간다.
            log.warn("이름 해소 실패로 AST 훑기 폴백 — 참조 해석 정확도가 떨어진다: kind={}, dialect={}",
                    parsed.kind(), dialect.token());
            fromWalk(parsed, dialect, columns, columnKeys, tables);
            markBound(parsed, bound);
        }

        Set<String> names = new TreeSet<>();
        tables.forEach(table -> names.add(table.name()));
        return new References(columns, new ArrayList<>(names), bareNames(parsed, bound),
                new ArrayList<>(unqualified), new ArrayList<>(tables));
    }

    // -- 이름 해소 경로 --------------------------------------------------

    private static void fromScopes(Scope rootScope, Dialect dialect, Map<String, Object> manifest,
                                   List<ColumnRef> columns, Set<TableName> tables,
                                   Set<String> columnKeys, Set<UnqualifiedColumn> unqualified) {
        for (Scope scope : rootScope.traverse()) {
            for (Table table : scope.tables()) {
                if (table.name() == null || table.name().isBlank()) {
                    continue;
                }
                // 이름이 테이블 자리에 있어도 가리키는 것이 CTE 면 참조가 아니다.
                if (scope.sources().get(table.aliasOrName()) instanceof Table) {
                    tables.add(TableName.of(table));
                }
            }

            Set<TableName> physicalSources = new LinkedHashSet<>();
            for (Object source : scope.sources().values()) {
                if (source instanceof Table table && table.name() != null && !table.name().isBlank()) {
                    physicalSources.add(TableName.of(table));
                }
            }
            boolean hasPhysicalSource = scope.sources().values().stream()
                    .anyMatch(source -> source instanceof Table);
            Select select = scope.expression() instanceof Select block ? block : null;

            for (Column column : scope.columns()) {
                String name = column.name();
                if (name == null || name.isBlank() || dialect.isPseudoColumn(column)) {
                    continue;
                }
                String qualifier = column.qualifier();
                String freeQualifier = null;
                String schema = null;

                if (qualifier != null) {
                    Optional<Object> source = scope.resolve(qualifier);
                    if (source.isEmpty()) {
                        if (manifest != null && !matchesTable(manifest, qualifier)) {
                            freeQualifier = qualifier;
                            qualifier = null;
                        }
                    } else if (!(source.get() instanceof Table resolved)) {
                        continue;  // 한정자가 CTE·파생이다 — projection 참조
                    } else {
                        String real = resolved.name();
                        schema = TableName.of(resolved).schema();
                        if (real != null && !real.equals(qualifier)) {
                            qualifier = real;
                        }
                    }
                } else {
                    // GROUP BY·ORDER BY·HAVING·QUALIFY 가 같은 블록의 SELECT 별칭을 되짚는 자리다. 투영·WHERE·조인 조건에서는
                    // 별칭과 이름이 같아도 입력 컬럼이다 — `SUM(amt) AS amt` 의 `amt`.
                    if (select != null && column.findAncestor(Select.class).orElse(null) == select
                            && AstNodes.aliasableClauseOf(column) != null
                            && AstNodes.projectionAlias(select, name) != null) {
                        continue;  // SELECT 별칭 자기-참조
                    }
                    if (!hasPhysicalSource) {
                        continue;  // 소스가 전부 CTE·파생이다 — projection 참조
                    }
                }

                String key = schema + "\t" + qualifier + "\t" + name;
                if (columnKeys.add(key)) {
                    columns.add(new ColumnRef(qualifier, name, freeQualifier, schema));
                }
                if (column.qualifier() == null) {
                    unqualified.add(new UnqualifiedColumn(name, new ArrayList<>(physicalSources)));
                }
            }
        }
    }

    /**
     * {@link #extract} 가 manifest 에서 읽는 것 전부 — 한정자를 대조하는 semantic table 이름과 relation alias. 이것과 문장·방언이
     * 같으면 references 가 같다. manifest 가 null 이면 null 이다 — 대조하지 않는 것과 빈 목록에 대조하는 것은 결과가 다르다.
     *
     * <p>함정: extract 가 manifest 의 다른 값을 읽게 되면 여기에 더할 것. 빠지면 이것을 키로 references 를 호출 사이에
     * 다시 쓰는 쪽이 바뀐 Semantic Layer 에 옛 references 를 낸다.
     */
    static Set<String> manifestQualifiers(Map<String, Object> manifest) {
        if (manifest == null) {
            return null;
        }
        Set<String> names = new TreeSet<>();
        if (manifest.get("semantic_tables") instanceof List<?> list) {
            for (Object entry : list) {
                if (!(entry instanceof Map<?, ?> model)) {
                    continue;
                }
                names.add(String.valueOf(model.get("name")));
                if (model.get("node_relation") instanceof Map<?, ?> relation) {
                    names.add(String.valueOf(relation.get("alias")));
                }
            }
        }
        return names;
    }

    // 함정: 여기서 manifest 의 무엇을 읽는지 바꾸면 manifestQualifiers 도 같이 바꿀 것.
    private static boolean matchesTable(Map<String, Object> manifest, String qualifier) {
        Object models = manifest.get("semantic_tables");
        if (!(models instanceof List<?> list)) {
            return false;
        }
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> model)) {
                continue;
            }
            if (qualifier.equalsIgnoreCase(String.valueOf(model.get("name")))) {
                return true;
            }
            if (model.get("node_relation") instanceof Map<?, ?> relation
                    && qualifier.equalsIgnoreCase(String.valueOf(relation.get("alias")))) {
                return true;
            }
        }
        return false;
    }

    // -- 폴백 경로 ------------------------------------------------------

    private static void fromWalk(Expression parsed, Dialect dialect, List<ColumnRef> columns,
                                 Set<String> columnKeys, Set<TableName> tables) {
        Map<String, TableName> aliasToTable = aliasMap(parsed);
        for (Expression node : parsed.walk()) {
            if (node instanceof Table table) {
                if (table.name() != null && !table.name().isBlank()) {
                    tables.add(TableName.of(table));
                }
            } else if (node instanceof Column column) {
                String name = column.name();
                if (name == null || name.isBlank() || dialect.isPseudoColumn(column)) {
                    continue;
                }
                String qualifier = column.qualifier();
                String schema = null;
                if (qualifier != null && aliasToTable.containsKey(qualifier)) {
                    TableName table = aliasToTable.get(qualifier);
                    qualifier = table.name();
                    schema = table.schema();
                }
                if (columnKeys.add(schema + "\t" + qualifier + "\t" + name)) {
                    columns.add(new ColumnRef(qualifier, name, null, schema));
                }
            }
        }
    }

    /** 별칭 → 실테이블명. {@code FROM x x} 처럼 같으면 담지 않는다. */
    private static Map<String, TableName> aliasMap(Expression parsed) {
        Map<String, TableName> aliasToTable = new LinkedHashMap<>();
        for (Table table : parsed.findAll(Table.class)) {
            String alias = table.aliasName();
            String name = table.name();
            if (alias != null && name != null && !alias.equals(name)) {
                aliasToTable.put(alias, TableName.of(table));
            }
        }
        return aliasToTable;
    }

    // -- bare names -----------------------------------------------------

    /**
     * 어떤 자리에도 묶이지 않은 식별자 — 테이블 이름도, 한정자도, 컬럼도, 별칭도 아닌 것.
     * expression 이름 후보라 호출자가 카탈로그와 맞춰 본다.
     */
    private static void markBound(Expression parsed, Set<Identifier> bound) {
        for (TableAlias alias : parsed.findAll(TableAlias.class)) {
            bound.addAll(alias.findAll(Identifier.class));
        }
        for (Expression node : parsed.walk()) {
            if (node instanceof Table table) {
                for (String key : List.of("this", "db", "catalog")) {
                    Expression part = table.node(key);
                    if (part != null) {
                        // findAll 은 자기 자신을 포함한다 — 한정자 node 가 곧 Identifier 인 경우도 덮인다.
                        bound.addAll(part.findAll(Identifier.class));
                    }
                }
            } else if (node instanceof Column column) {
                bound.addAll(column.findAll(Identifier.class));
            }
        }
    }

    private static List<String> bareNames(Expression parsed, Set<Identifier> bound) {
        Set<String> names = new TreeSet<>();
        for (Identifier identifier : parsed.findAll(Identifier.class)) {
            if (bound.contains(identifier)) {
                continue;
            }
            Expression parent = identifier.parent();
            if (parent == null || parent instanceof DataType || parent instanceof Anonymous) {
                continue;
            }
            // 별칭 자신은 이름이 아니라 그 자리의 라벨이다.
            if (parent instanceof Alias alias && alias.node("alias") == identifier) {
                continue;
            }
            if (identifier.name() != null && !identifier.name().isBlank()) {
                names.add(identifier.name());
            }
        }
        return new ArrayList<>(names);
    }
}
