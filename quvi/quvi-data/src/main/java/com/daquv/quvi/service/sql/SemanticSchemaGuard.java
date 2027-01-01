package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.service.federation.LoadName;
import com.daquv.quvi.service.sl.manifest.ManifestColumns;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Count;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Lambda;
import com.daquv.quvi.sqlast.exp.Lateral;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Neg;
import com.daquv.quvi.sqlast.exp.Pivot;
import com.daquv.quvi.sqlast.exp.PivotAlias;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.service.sql.access.AccessDenial;
import com.daquv.quvi.service.sql.access.RequestAttributes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 문장이 semantic schema 밖의 테이블·컬럼을 짚었는지 판정하고, 짚지 않았으면 {@code *}·{@code t.*} 를 semantic 컬럼으로 편다.
 *
 * <p>밖 = 그 참조가 속한 테이블의 활성 컬럼(semantic 이름 또는 물리 컬럼)이 아닌 것, 그리고 Semantic Layer 에 없는 테이블. 문장이
 * 스스로 정의한 이름(CTE·파생 테이블·SELECT 별칭)과 Semantic Layer 가 아닌 정당한 소스(적재 이름, DUAL, 호출자가 밝힌 main DB 밖
 * 테이블)는 판정하지 않는다 — 그 이름이 무엇을 읽는지는 DB 가 정하고, 그 안쪽 문장은 따로 판정받는다.
 *
 * <p>이름 해소를 마친 문장을 받지만 semantic 이름도 받는다 — 분석기가 실패해 해소 없이 온 문장도 같은 판정을 받아야 한다.
 */
final class SemanticSchemaGuard {

    /** {@code unreadable} 이 있으면 판정할 수 없었다 — 거부 모드에서는 실행하지 않는다. {@code spelled} 는 통과했을 때만 찬다. */
    record Verdict(String sql, SemanticSchemaRefusal refusal, String unreadable, List<Spelled> spelled) {

        Verdict(String sql, SemanticSchemaRefusal refusal, String unreadable) {
            this(sql, refusal, unreadable, List.of());
        }

        static Verdict pass(String sql) {
            return new Verdict(sql, null, null);
        }

        boolean passed() {
            return refusal == null && unreadable == null;
        }
    }

    /**
     * 편 {@code *} 하나 — {@code written} 은 판정받은 문장에 쓰인 {@code *}·{@code t.*} 그대로, {@code columns} 는 그 자리에 들어간
     * 열 목록, {@code table} 은 편 semantic table 이름(여럿이면 쉼표로 잇는다).
     */
    record Spelled(String written, String columns, String table) {
    }

    private static final String UNREADABLE =
            "The statement could not be read to check it against the semantic schema, so it was not run.";
    private static final String STAR_MODIFIERS =
            "Write the columns instead of '*' with EXCEPT, EXCLUDE, RENAME or REPLACE — it cannot be checked against"
                    + " the semantic schema.";
    private static final String WORD_SCOPED_FIELDS =
            "Write the fields instead of FIELDS(...) — it reads fields the semantic schema does not list, so it cannot"
                    + " be checked against the semantic schema.";
    private static final String RELATIONSHIPS_UNREADABLE =
            "The object metadata needed to follow a relationship path could not be read, so the statement could not"
                    + " be checked against the semantic schema and was not run.";
    private static final String UNNAMED_SOURCE =
            "Give every subquery in FROM a name when the statement reads '*' from more than one source.";

    /** 한정자가 테이블이 아니라 시퀀스인 {@code seq.CURRVAL} — 컬럼 참조가 아니다. 대문자. */
    private static final Map<String, Set<String>> SEQUENCE_VALUES = Map.of(
            "oracle", Set.of("CURRVAL", "NEXTVAL"),
            "snowflake", Set.of("NEXTVAL"),
            "sap_iq", Set.of("CURRVAL", "NEXTVAL"),
            "db2", Set.of("CURRVAL", "NEXTVAL"),
            "cubrid", Set.of("CURRVAL", "CURRENT_VALUE", "NEXTVAL", "NEXT_VALUE"));

    private SemanticSchemaGuard() {
    }

    /**
     * 관계 경로({@code Account.Owner.Name})의 한 칸을 따라가는 길 — 객체의 그 관계를 맡은 lookup field 와 그것이 가리키는 객체들.
     * 관계가 아니면 {@code null}. 다형 관계는 대상이 여럿이다.
     */
    @FunctionalInterface
    interface Relationships {
        Relationship of(String object, String relationship);
    }

    record Relationship(String field, List<String> targets) {
    }

    private record SchemaTable(String name, String table, String schema, String database, String sourceId,
                                 Set<String> columns, List<String> physicalColumns, boolean projected) {

        boolean has(String column) {
            return columns.contains(column.toLowerCase(Locale.ROOT));
        }
    }

    /** SEMANTIC 은 Semantic Layer 의 테이블, OUTSIDE 는 밖의 테이블, OTHER 는 판정하지 않는 소스(문장이 정의했거나 정당한 밖). */
    private enum Kind { SEMANTIC, OUTSIDE, OTHER }

    /**
     * @param key        한정자로 불리는 이름(소문자). 이름 없는 파생 테이블이면 {@code null}
     * @param writtenKey 그 이름을 원문 그대로 — {@code *} 를 펼 때 한정자로 쓴다
     * @param definedBy  OTHER 가 문장이 정의한 소스면 그 블록. 내보내는 이름을 읽는 곳이다
     */
    private record Source(Kind kind, List<SchemaTable> semantic, String key, String writtenKey, String written,
                          Scope definedBy, List<String> aliasColumns, Set<String> fixedOutputs) {
    }

    /**
     * @param under 그 별칭 아래 묶인 소스 노드. ARRAY JOIN 의 별칭은 배열 원소라 없다
     * @param made  그 별칭이 스스로 만드는 열 이름(소문자) — PIVOT 의 IN 값과 그 별칭, UNPIVOT 의 값·이름 열
     */
    private record Grouping(List<Expression> under, Set<String> made) {
    }

    /**
     * @param targetSourceId 문장이 실행될 DB Source — 같은 이름의 테이블이 다른 소스에만 있으면 이 소스의 그 테이블은 밖이다. 모르면 null
     */
    static Verdict judge(String sql, Dialect dialect, Map<String, Object> manifest, Object targetSourceId,
                         RequestAttributes attributes) {
        return judge(sql, dialect, manifest, targetSourceId, null, attributes, null);
    }

    /**
     * @param targetDatabase semantic table 이 database 를 비웠을 때 읽는 그 DB Source 의 기본 database. {@code null} 이면 모른다 —
     *                       그때 문장에 적힌 database 는 견주지 않는다
     * @param relationships 관계 경로를 읽는 방언에서 경로를 따라갈 길. {@code null} 이면 따라갈 수 없다 — 그 방언의 관계 경로는 밖이다
     */
    static Verdict judge(String sql, Dialect dialect, Map<String, Object> manifest, Object targetSourceId,
                         String targetDatabase, RequestAttributes attributes, Relationships relationships) {
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            return new Verdict(sql, null, UNREADABLE);
        }
        Scope root = ScopeBuilder.build(parsed, dialect).orElse(null);
        if (root == null) {
            return new Verdict(sql, null, UNREADABLE);
        }
        if (scopesFieldsByWord(parsed, dialect)) {
            return new Verdict(sql, null, WORD_SCOPED_FIELDS);
        }
        Judgement judgement = new Judgement(sql, dialect, semanticTables(manifest, attributes), parsed,
                targetSourceId == null ? null : String.valueOf(targetSourceId), targetDatabase, relationships);
        return judgement.run(root);
    }

    // FIELDS(ALL) 는 컬럼을 하나도 짚지 않은 채 객체의 field 를 다 읽는다 — 짚은 것이 없어 판정이 통과로 떨어진다.
    private static boolean scopesFieldsByWord(Expression parsed, Dialect dialect) {
        if (dialect.wordArgumentFunctions().isEmpty()) {
            return false;
        }
        return parsed.findAll(Anonymous.class).stream().anyMatch(call -> call.string("this") != null
                && dialect.wordArgumentFunctions().contains(call.string("this").toUpperCase(Locale.ROOT)));
    }

    private static final class Judgement {

        private final String sql;
        private final Dialect dialect;
        private final List<SchemaTable> tables;
        private final String targetSourceId;
        private final String targetDatabase;
        private final Relationships relationships;
        private boolean relationshipsUnreadable;
        /** 문장이 지은 테이블 이름 — 테이블·파생 별칭과 CTE 이름. 소문자. */
        private final Set<String> declaredNames = new HashSet<>();
        private final Map<Expression, Scope> scopeByQuery = new IdentityHashMap<>();
        // Scope 는 equals 를 두지 않아 동일성으로 갈린다 — 순서는 traverse 순서(원문 안쪽부터)로 둔다.
        private final Map<Scope, List<Source>> sourcesByScope = new LinkedHashMap<>();
        private final Map<Scope, Map<String, Grouping>> namesInFrom = new IdentityHashMap<>();
        private final Map<Scope, Optional<Set<String>>> outputs = new IdentityHashMap<>();
        private final Map<Expression, Source> sourceByNode = new IdentityHashMap<>();
        private final Set<Scope> computing = Collections.newSetFromMap(new IdentityHashMap<>());

        Judgement(String sql, Dialect dialect, List<SchemaTable> tables, Expression parsed, String targetSourceId,
                  String targetDatabase, Relationships relationships) {
            this.sql = sql;
            this.dialect = dialect;
            this.tables = tables;
            this.targetSourceId = targetSourceId;
            this.targetDatabase = targetDatabase;
            this.relationships = relationships;
            for (TableAlias alias : parsed.findAll(TableAlias.class)) {
                if (alias.node("this") instanceof Identifier id && id.name() != null) {
                    declaredNames.add(lower(id.name()));
                }
            }
        }

        Verdict run(Scope root) {
            List<Scope> scopes = root.traverse();
            scopes.forEach(scope -> scopeByQuery.put(scope.expression(), scope));
            for (Scope scope : scopes) {
                if (scope.expression() instanceof Select select) {
                    sourcesByScope.put(scope, directSources(select, scope));
                }
            }
            Set<String> outsideTables = new LinkedHashSet<>();
            Set<String> outsideColumns = new LinkedHashSet<>();
            for (Map.Entry<Scope, List<Source>> entry : sourcesByScope.entrySet()) {
                for (Source source : entry.getValue()) {
                    if (source.kind() == Kind.OUTSIDE) {
                        outsideTables.add(source.written());
                    }
                }
                judgeColumns(entry.getKey(), (Select) entry.getKey().expression(), outsideColumns);
            }
            if (relationshipsUnreadable) {
                return new Verdict(sql, null, RELATIONSHIPS_UNREADABLE);
            }
            if (!outsideTables.isEmpty()) {
                List<String> names = List.copyOf(outsideTables);
                return new Verdict(sql, new SemanticSchemaRefusal(SemanticSchemaRefusal.UNKNOWN_TABLE, names,
                        (names.size() == 1 ? "Table " + quoted(names) + " is" : "Tables " + quoted(names) + " are")
                                + " not in the semantic schema, so the statement was not run."
                                + " Use only the tables the schema lists."), null);
            }
            if (!outsideColumns.isEmpty()) {
                return columnRefusal(List.copyOf(outsideColumns));
            }
            return expandStars();
        }

        private Verdict columnRefusal(List<String> names) {
            return new Verdict(sql, new SemanticSchemaRefusal(SemanticSchemaRefusal.UNKNOWN_COLUMN, names,
                    (names.size() == 1 ? "Column " + quoted(names) + " is" : "Columns " + quoted(names) + " are")
                            + " not in the semantic schema of the table it is read from, so the statement was not"
                            + " run. Use only the columns the table schema lists; a column of an outer query's table"
                            + " is written with that table's name, and a column of a table function, LATERAL or APPLY"
                            + " with its alias."), null);
        }

        // -- 소스 -----------------------------------------------------------

        private List<Source> directSources(Select select, Scope scope) {
            List<Expression> nodes = new ArrayList<>();
            if (select.from() != null) {
                collect(select.from().node("this"), nodes);
            }
            for (Expression join : select.joins()) {
                collect(((Join) join).target(), nodes);
            }
            namesInFrom.put(scope, namesInFrom(select));
            List<Source> out = new ArrayList<>();
            for (Expression node : nodes) {
                Source source = sourceOf(node, scope);
                sourceByNode.put(node, source);
                out.add(source);
            }
            return out;
        }

        private static void collect(Expression source, List<Expression> into) {
            if (source == null) {
                return;
            }
            collectOwn(source, into);
            for (Expression join : source.list("joins")) {
                collect(((Join) join).target(), into);
            }
        }

        /** {@code source} 에 이어진 조인은 뺀, 그 자리만의 소스. */
        private static void collectOwn(Expression source, List<Expression> into) {
            Subquery group = groupOf(source);
            if (group != null) {
                collect(group.node("this"), into);
            } else {
                into.add(source);
            }
        }

        /**
         * 그 자리가 괄호로 묶은 조인이면 그 괄호, 아니면 {@code null}. LATERAL·APPLY 의 우변이 묶음이어도 그것이다 — 파생 테이블
         * 하나로 보면 안쪽 테이블이 판정 없이 통과한다.
         */
        private static Subquery groupOf(Expression source) {
            Expression at = source;
            while (at instanceof Lateral lateral && !lateral.flag("view")) {
                at = lateral.node("this");
            }
            return at instanceof Subquery subquery && AstNodes.groupsSources(subquery) ? subquery : null;
        }

        /**
         * FROM 이 세웠지만 소스로 싣지 않는 이름(소문자)과 그것이 묶은 것 — PIVOT·괄호로 묶은 조인·ARRAY JOIN 의 별칭.
         * 컬럼 이름이 아니다.
         */
        private static Map<String, Grouping> namesInFrom(Select select) {
            Map<String, Grouping> out = new HashMap<>();
            if (select.from() != null) {
                addNamesInFrom(select.from().node("this"), out);
            }
            addNamesInJoins(select.joins(), out);
            return out;
        }

        private static void addNamesInFrom(Expression source, Map<String, Grouping> into) {
            if (source == null) {
                return;
            }
            // PIVOT 은 그 자리의 소스만 읽는다 — 뒤에 이은 조인의 소스는 그 별칭 아래가 아니다.
            List<Expression> under = new ArrayList<>();
            collectOwn(source, under);
            Subquery group = groupOf(source);
            // 묶음의 별칭은 안쪽 PIVOT 이 만든 열도, 이어 붙인 PIVOT 은 앞선 PIVOT 이 만든 열도 그대로 낸다.
            Set<String> made = new HashSet<>();
            if (group != null) {
                addMadeNamesUnder(group.node("this"), made);
                addAlias(group, under, made, into);
            }
            for (Expression pivot : (group != null ? group : source).list("pivots")) {
                addMadeNames(pivot, made);
                addAlias(pivot, under, made, into);
            }
            if (group != null) {
                addNamesInFrom(group.node("this"), into);
            }
            addNamesInJoins(source.list("joins"), into);
        }

        private static void addNamesInJoins(List<Expression> joins, Map<String, Grouping> into) {
            for (Expression join : joins) {
                addNamesInFrom(((Join) join).target(), into);
                join.list("expressions").forEach(exploded -> addAlias(exploded, List.of(), Set.of(), into));
            }
        }

        private static void addAlias(Expression node, List<Expression> under, Set<String> made,
                                     Map<String, Grouping> into) {
            Expression alias = node.node("alias");
            Expression name = alias instanceof TableAlias ? alias.node("this") : alias;
            if (name instanceof Identifier id && id.name() != null) {
                Grouping grouping = into.computeIfAbsent(lower(id.name()),
                        key -> new Grouping(new ArrayList<>(), new HashSet<>()));
                grouping.under().addAll(under);
                grouping.made().addAll(made);
            }
        }

        /** {@code source} 와 거기 이어진 조인의 PIVOT 들이 만든 열 이름 — 괄호로 묶은 조인은 그 안까지. */
        private static void addMadeNamesUnder(Expression source, Set<String> into) {
            if (source == null) {
                return;
            }
            Subquery group = groupOf(source);
            if (group != null) {
                addMadeNamesUnder(group.node("this"), into);
            }
            (group != null ? group : source).list("pivots").forEach(pivot -> addMadeNames(pivot, into));
            source.list("joins").forEach(join -> addMadeNamesUnder(((Join) join).target(), into));
        }

        /**
         * PIVOT 이 만드는 열은 IN 값이나 그 별칭이고, 집계에 별칭이 있으면 둘을 밑줄로 이은 이름이다(잇는 순서는 방언마다 다르다).
         * UNPIVOT 이 만드는 열은 값 열과 이름 열이다 — IN 목록은 접혀 없어지는 원래 열이라 만든 이름이 아니다.
         */
        private static void addMadeNames(Expression pivot, Set<String> into) {
            List<Expression> fields = pivot.list("fields");
            if (pivot.flag("unpivot")) {
                List<Column> columns = new ArrayList<>();
                pivot.list("expressions").forEach(measure -> columnsOutsideQueries(measure, columns));
                fields.forEach(field -> columnsOutsideQueries(field.node("this"), columns));
                columns.stream().filter(column -> column.identifier() != null && column.name() != null)
                        .forEach(column -> into.add(lower(column.name())));
                return;
            }
            List<String> values = new ArrayList<>();
            for (Expression field : fields) {
                for (Expression value : field.list("expressions")) {
                    Expression name = value instanceof PivotAlias aliased ? aliased.node("alias") : value;
                    if (name instanceof Identifier id && id.name() != null) {
                        values.add(lower(id.name()));
                    } else if (name instanceof Literal literal && literal.value() != null) {
                        values.add(lower(literal.value()));
                        // Snowflake 는 문자열 값의 따옴표까지 열 이름에 둔다.
                        if (literal.isString()) {
                            values.add("'" + lower(literal.value()) + "'");
                        } else {
                            // BigQuery 는 숫자 값을 이름으로 쓸 수 있게 바꾼다: 2023 → _2023, 1.0 → _1_point_0.
                            values.add("_" + literal.value().replace(".", "_point_"));
                        }
                    } else if (name instanceof Neg negative && negative.node("this") instanceof Literal literal
                            && literal.value() != null && !literal.isString()) {
                        // BigQuery 의 음수: -1 → minus_1.
                        values.add("minus_" + literal.value().replace(".", "_point_"));
                    } else if (name instanceof Column column && column.identifier() != null
                            && column.name() != null) {
                        values.add(lower(column.name()));
                    }
                }
            }
            into.addAll(values);
            for (Expression measure : pivot.list("expressions")) {
                if (measure instanceof Alias alias && alias.node("alias") instanceof Identifier id
                        && id.name() != null) {
                    String aggregate = lower(id.name());
                    for (String value : values) {
                        into.add(value + "_" + aggregate);
                        into.add(aggregate + "_" + value);
                    }
                }
            }
        }

        private Source sourceOf(Expression node, Scope scope) {
            if (node instanceof Table table) {
                String key = table.aliasOrName() == null ? null : lower(table.aliasOrName());
                String writtenKey = aliasText(table.node("alias"));
                String written = tableText(table);
                if (writtenKey == null) {
                    writtenKey = written;
                }
                if (table.identifier() == null) {
                    // 테이블 함수 — 읽는 것이 테이블이 아니다.
                    return new Source(Kind.OTHER, List.of(), key, writtenKey, written, null, null,
                            functionOutputs(table));
                }
                String name = table.name();
                CTE cte = table.node("db") == null ? AstNodes.visibleCte(table, dialect) : null;
                if (cte != null) {
                    return new Source(Kind.OTHER, List.of(), key, writtenKey, written,
                            scopeByQuery.get(unwrap(cte.node("this"))), aliasColumns((TableAlias) cte.node("alias")),
                            null);
                }
                List<SchemaTable> matched = match(table);
                if (!matched.isEmpty()) {
                    return new Source(Kind.SEMANTIC, matched, key, writtenKey, written, null, null, null);
                }
                if (table.node("db") == null && "dual".equalsIgnoreCase(name)) {
                    return new Source(Kind.OTHER, List.of(), key, writtenKey, written, null, null, Set.of("dummy"));
                }
                if (LoadName.looksLoaded(name)) {
                    return new Source(Kind.OTHER, List.of(), key, writtenKey, written, null, null, null);
                }
                return new Source(Kind.OUTSIDE, List.of(), key, writtenKey, written, null, null, null);
            }
            String alias = node.node("alias") instanceof TableAlias tableAlias
                    && tableAlias.node("this") instanceof Identifier id ? id.name() : null;
            String writtenAlias = aliasText(node.node("alias"));
            if (node instanceof Subquery subquery) {
                Expression inner = unwrap(subquery);
                Scope derived = null;
                for (Scope child : scope.children()) {
                    if (child.expression() == inner) {
                        derived = child;
                        break;
                    }
                }
                return new Source(Kind.OTHER, List.of(), alias == null ? null : lower(alias), writtenAlias, alias,
                        derived, node.node("alias") instanceof TableAlias tableAlias ? aliasColumns(tableAlias) : null,
                        null);
            }
            // LATERAL·APPLY 의 우변은 파생 테이블·테이블 함수처럼 이름을 낸다 — 그 안쪽 블록은 따로 판정받는다.
            Expression inner = node.node("this");
            if (!node.flag("view") && (inner instanceof Subquery || inner instanceof Table)) {
                return sourceOf(inner, scope);
            }
            // LATERAL VIEW explode(arr) e AS c 는 AS 뒤 목록을 낸다. 모르는 우변은 아무 이름도 내지 않는 것으로 둔다.
            List<String> columns = node.flag("view") ? identifierNames(node.list("columns")) : null;
            return new Source(Kind.OTHER, List.of(), alias == null ? null : lower(alias), writtenAlias, alias,
                    null, null, columns == null ? Set.of() : lowerSet(columns));
        }

        // 별칭의 열 목록이 없으면 이름을 모른다 — 그때는 아무 이름도 내지 않는 것으로 둔다. 무엇이든 낼 수 있는 소스로 두면 같은
        // 블록의 숨긴 열을 한정자 없이 읽어도 통과하고, DB 는 그 숨긴 열을 읽는다. 그 함수의 열은 별칭을 붙여 쓰게 한다.
        private static Set<String> functionOutputs(Table table) {
            Set<String> out = new LinkedHashSet<>();
            List<String> columns = table.node("alias") instanceof TableAlias alias ? aliasColumns(alias) : null;
            if (columns != null) {
                out.addAll(lowerSet(columns));
            } else {
                // UNNEST(배열) AS u 의 원소 열은 u 다(postgres·bigquery·duckdb). 다른 함수는 별칭이 열 이름인지 알 수 없다
                // — 별칭이 표 별칭일 뿐이면 같은 이름의 숨긴 열이 그 자리로 읽힌다.
                if (table.aliasName() != null && table.node("this") instanceof Anonymous call
                        && "UNNEST".equalsIgnoreCase(call.string("this")) && call.list("expressions").size() == 1) {
                    out.add(lower(table.aliasName()));
                }
                if (table.flag("ordinality")) {
                    out.add("ordinality");
                }
            }
            if (table.flag("offset")) {
                out.add(table.node("offsetAlias") instanceof Identifier id && id.name() != null
                        ? lower(id.name()) : "offset");
            }
            return out;
        }

        private List<SchemaTable> match(Table table) {
            Identifier identifier = table.identifier();
            String name = identifier.name();
            boolean quoted = identifier.quoted();
            String schema = identifierName(table.node("db"));
            String catalog = identifierName(table.node("catalog"));
            List<SchemaTable> out = new ArrayList<>();
            for (SchemaTable candidate : tables) {
                if (!sameName(candidate.table(), name, quoted) || !onTarget(candidate)) {
                    continue;
                }
                // 비어 있는 schema 는 소스의 기본값인데 그 값을 모른다 — 어느 한정자와도 맞는 쪽으로 둔다.
                if (schema != null && (candidate.schema() != null || candidate.database() != null)
                        && !schema.equalsIgnoreCase(candidate.schema()) && !schema.equalsIgnoreCase(candidate.database())) {
                    continue;
                }
                String database = candidate.database() != null ? candidate.database() : targetDatabase;
                if (catalog != null && database != null && !catalog.equalsIgnoreCase(database)) {
                    continue;
                }
                out.add(candidate);
            }
            // 이름 해소는 문장이 지은 이름(별칭·CTE)과 접어서 같은 테이블을 물리 이름으로 바꾸지 않는다 — DB 는 쓰인 이름
            // 그대로의 테이블을 읽으므로 semantic 이름으로 받아 주면 import 하지 않은 테이블이 통과한다.
            if (out.isEmpty() && schema == null && catalog == null && !declaredNames.contains(lower(name))) {
                // 이름 해소가 돌지 못한 문장 — semantic 테이블 이름 그대로다.
                for (SchemaTable candidate : tables) {
                    if (sameName(candidate.name(), name, quoted) && onTarget(candidate)) {
                        out.add(candidate);
                    }
                }
            }
            return out;
        }

        private boolean onTarget(SchemaTable table) {
            return targetSourceId == null || table.sourceId() == null || table.sourceId().equals(targetSourceId);
        }

        // -- 컬럼 판정 ------------------------------------------------------

        private void judgeColumns(Scope scope, Select select, Set<String> outside) {
            for (Column column : scope.columns()) {
                judgeColumn(scope, column, outside,
                        name -> namesSelectAlias(column, select, name) || bareColumnKnown(scope, name));
            }
            if (select.from() != null) {
                List<Source> left = new ArrayList<>();
                judgeSource(scope, select.from().node("this"), left, left, outside);
                judgeJoins(scope, select.joins(), left, outside, true);
            }
        }

        private void judgeColumn(Scope scope, Column column, Set<String> outside, Predicate<String> bareKnown) {
            Identifier identifier = column.identifier();
            if (identifier != null && (identifier.name() == null || identifier.name().isBlank()
                    || dialect.isPseudoColumn(column))) {
                return;
            }
            if (identifier != null && column.qualifier() != null && dialect.relationshipPaths()
                    && judgedAsPath(scope, column, outside)) {
                return;
            }
            List<Identifier> path = column.path();
            if (identifier == null && path.size() == 1 && readsUnprojectedUnder(scope, path.get(0).name())) {
                // 묶인 소스의 열을 한 이름으로 내는 별칭이라 SELECT 항목이어도 펴지 못한다 — 조인은 양쪽의 같은 열이
                // 모호해지고, PIVOT 은 원래 열을 그대로 내지 않는다.
                if (!(column.parent() instanceof Count)) {
                    outside.add(starText(column));
                }
                return;
            }
            // 마지막 이름은 `t.*` 일 때만 소스일 수 있다 — 아니면 그것이 컬럼이나 field 다.
            int named = sourcePosition(scope, identifier == null ? path : path.subList(0, path.size() - 1));
            if (named >= 0) {
                Source source = resolve(scope, path.get(named).name());
                if (source.kind() != Kind.SEMANTIC) {
                    return;
                }
                if (named + 1 < path.size()) {
                    if (!knownPath(path, named + 1, name -> allHave(source, name))) {
                        outside.add(text(path.get(named + 1)));
                    }
                } else if (!isSelectItem(column) && !(column.parent() instanceof Count) && !allProjected(source)) {
                    // 펴기는 SELECT 항목인 `t.*` 만 다룬다. 다른 자리(row_to_json(t.*))의 것은 숨긴 열까지 읽고, 열 목록으로
                    // 펴면 인자 수가 바뀐다. COUNT(t.*) 는 행을 셀 뿐이지만 COUNT(DISTINCT t.*) 는 값을 읽는다.
                    outside.add(starText(column));
                }
                return;
            }
            if (path.isEmpty()) {
                return;
            }
            String first = path.get(0).name();
            boolean dotted = path.size() > 1 || identifier == null;
            Grouping grouping = dotted ? namedInFrom(scope, first) : null;
            if (grouping != null) {
                // 묶은 조인·PIVOT 의 별칭은 그 아래 소스의 열을 그대로 낸다 — 숨긴 열도 그 별칭으로 읽힌다.
                if (path.size() > 1 && !grouping.under().isEmpty()) {
                    List<Source> under = grouping.under().stream().map(sourceByNode::get).toList();
                    if (!knownPath(path, 1, name -> grouping.made().contains(lower(name))
                            || knownAmong(under, name))) {
                        outside.add(text(path.get(1)));
                    }
                }
                return;
            }
            if (dotted && (namesLambdaParameter(column, first) || isSequenceValue(column))) {
                return;
            }
            if (!knownPath(path, 0, bareKnown)) {
                outside.add(text(path.get(0)));
            }
        }

        private static boolean isSelectItem(Column column) {
            return column.parent() instanceof Select select
                    && select.projections().stream().anyMatch(projection -> projection == column);
        }

        /**
         * 이름들 중 소스를 부른 자리, 없으면 -1 — 그 다음 이름이 컬럼이고 나머지는 그 컬럼 안의 field 다.
         *
         * <p>함정: 마지막 점 앞만 소스로 보면 {@code o.note.memo} 의 숨긴 {@code note} 가 테이블 이름으로 읽혀 통과한다. 앞에서부터
         * 찾되, 뒤 이름이 그 schema 의 테이블이면({@code sales.t_order.amt}) 앞 이름은 별칭과 같아도 schema 다.
         */
        private int sourcePosition(Scope scope, List<Identifier> qualifiers) {
            for (int i = 0; i < qualifiers.size(); i++) {
                if (resolve(scope, qualifiers.get(i).name()) != null && !isSchemaOfLaterName(scope, qualifiers, i)) {
                    return i;
                }
            }
            return -1;
        }

        private boolean isSchemaOfLaterName(Scope scope, List<Identifier> qualifiers, int at) {
            String name = qualifiers.get(at).name();
            for (Identifier later : qualifiers.subList(at + 1, qualifiers.size())) {
                Source source = resolve(scope, later.name());
                if (source != null && source.semantic().stream().anyMatch(table ->
                        name.equalsIgnoreCase(table.schema()) || name.equalsIgnoreCase(table.database()))) {
                    return true;
                }
            }
            return false;
        }

        /** 컬럼 이름 자체에 점이 든 열(ClickHouse 의 Nested {@code items.name})은 남은 경로 전체가 그 이름이다. */
        private static boolean knownPath(List<Identifier> path, int from, Predicate<String> known) {
            return known.test(path.get(from).name()) || (from + 1 < path.size() && known.test(String.join(".",
                    path.subList(from, path.size()).stream().map(Identifier::name).toList())));
        }

        /** {@code name} 이 FROM 이 세운 별칭이면 그것이 묶은 것, 아니면 {@code null}. 가장 안쪽 블록의 이름이 이긴다. */
        private Grouping namedInFrom(Scope scope, String name) {
            for (Scope at = scope; at != null; at = at.parent().orElse(null)) {
                Grouping grouping = namesInFrom.getOrDefault(at, Map.of()).get(lower(name));
                if (grouping != null) {
                    return grouping;
                }
            }
            return null;
        }

        /**
         * {@code name} 이 PIVOT·괄호로 묶은 조인의 별칭이고, 그 아래에 열 투영 뷰로 좁혀지지 않는 semantic table 이 있는가. 가장 안쪽
         * 블록의 이름이 이긴다 — 같은 블록에서는 그 별칭이 안쪽 소스의 같은 이름을 가린다.
         */
        private boolean readsUnprojectedUnder(Scope scope, String name) {
            String key = lower(name);
            for (Scope at = scope; at != null; at = at.parent().orElse(null)) {
                Grouping grouping = namesInFrom.getOrDefault(at, Map.of()).get(key);
                if (grouping != null) {
                    return grouping.under().stream().map(sourceByNode::get)
                            .anyMatch(source -> source.kind() == Kind.SEMANTIC && !allProjected(source));
                }
                if (sourcesByScope.getOrDefault(at, List.of()).stream().anyMatch(source -> key.equals(source.key()))) {
                    return false;
                }
            }
            return false;
        }

        private static boolean namesLambdaParameter(Column column, String name) {
            for (Lambda at = column.findAncestor(Lambda.class).orElse(null); at != null;
                    at = at.findAncestor(Lambda.class).orElse(null)) {
                if (at.list("expressions").stream().anyMatch(parameter -> parameter instanceof Identifier id
                        && name.equalsIgnoreCase(id.name()))) {
                    return true;
                }
            }
            return false;
        }

        private boolean isSequenceValue(Column column) {
            return column.identifier() != null && !column.identifier().quoted()
                    && SEQUENCE_VALUES.getOrDefault(dialect.token(), Set.of())
                            .contains(column.name().toUpperCase(Locale.ROOT));
        }

        // -- FROM 안의 컬럼 ---------------------------------------------------
        //
        // 이름 해소가 블록에 싣는 FROM 의 컬럼은 맨 위 조인의 ON 뿐이다. USING 목록·괄호로 묶은 조인의 ON·테이블 함수와
        // LATERAL VIEW·ARRAY JOIN 의 인자는 여기서 판정한다 — 빠뜨리면 숨긴 열을 그 자리로 읽는 문장이 통과한다.
        // 그 자리의 한정자 없는 이름은 블록 전체가 아니라 그보다 앞선 소스에서 찾는다: 인자는 함수 자신이나 뒤에 오는 소스가
        // 내는 이름을 읽지 못하므로, 블록 전체에서 찾으면 그것들이 내는 이름으로 숨긴 열이 통과한다.

        /** {@code source} 의 FROM 자리 컬럼을 {@code visible} 에 비춰 판정하고, 그것이 세운 소스를 {@code into} 에 더한다. */
        private void judgeSource(Scope scope, Expression source, List<Source> visible, List<Source> into,
                                 Set<String> outside) {
            List<Source> group = new ArrayList<>();
            judgeOwn(scope, source, visible, group, outside);
            judgeJoins(scope, source.list("joins"), group, outside, false);
            into.addAll(group);
        }

        private void judgeOwn(Scope scope, Expression source, List<Source> visible, List<Source> into,
                              Set<String> outside) {
            Subquery group = groupOf(source);
            if (group != null) {
                judgeSource(scope, group.node("this"), visible, into, outside);
                Set<String> made = new HashSet<>();
                addMadeNamesUnder(group.node("this"), made);
                judgePivots(scope, group, into, made, outside);
                return;
            }
            if (source instanceof Table table && table.identifier() == null) {
                judgeArguments(scope, table.node("this"), visible, outside);
            }
            if (source instanceof Lateral lateral) {
                Expression inner = lateral.node("this");
                if (lateral.flag("view")) {
                    judgeArguments(scope, inner, visible, outside);
                } else if (inner instanceof Table table && table.identifier() == null) {
                    judgeArguments(scope, table.node("this"), visible, outside);
                }
            }
            addSource(source, into);
            judgePivots(scope, source, into, new HashSet<>(), outside);
        }

        // PIVOT 의 집계 인자와 FOR 열, UNPIVOT 의 IN 목록은 그 자리의 소스(under)나 앞선 PIVOT 이 만든 열(made)을
        // 읽는다. PIVOT 의 IN 값과 UNPIVOT 의 값·이름 열은 새로 짓는 이름이라 컬럼 참조가 아니다.
        private void judgePivots(Scope scope, Expression source, List<Source> under, Set<String> made,
                                 Set<String> outside) {
            for (Expression pivot : source.list("pivots")) {
                boolean unpivot = pivot.flag("unpivot");
                List<Column> read = new ArrayList<>();
                if (!unpivot) {
                    pivot.list("expressions").forEach(measure -> columnsOutsideQueries(measure, read));
                }
                for (Expression field : pivot.list("fields")) {
                    if (unpivot) {
                        field.list("expressions").forEach(folded -> columnsOutsideQueries(folded, read));
                    } else {
                        columnsOutsideQueries(field.node("this"), read);
                    }
                }
                for (Column column : read) {
                    judgeColumn(scope, column, outside,
                            name -> made.contains(lower(name)) || knownAmong(under, name));
                }
                addMadeNames(pivot, made);
            }
        }

        private void judgeJoins(Scope scope, List<Expression> joins, List<Source> left, Set<String> outside,
                                boolean topLevel) {
            for (Expression node : joins) {
                Join join = (Join) node;
                List<Source> right = new ArrayList<>();
                if (join.target() != null) {
                    judgeSource(scope, join.target(), left, right, outside);
                }
                // USING (c) 는 양쪽의 c 를 읽는다 — 한쪽에만 숨긴 c 가 있어도 그것이 조인 조건이 된다.
                for (Expression using : join.list("using")) {
                    if (using instanceof Identifier identifier && identifier.name() != null
                            && (!knownAmong(left, identifier.name()) || !knownAmong(right, identifier.name()))) {
                        outside.add(text(identifier));
                    }
                }
                for (Expression exploded : join.list("expressions")) {
                    judgeArguments(scope, exploded, left, outside);
                }
                List<Source> joined = new ArrayList<>(left);
                joined.addAll(right);
                // 맨 위 조인의 ON 은 이름 해소가 이미 블록의 컬럼으로 실었다.
                if (!topLevel && join.on() != null) {
                    judgeArguments(scope, join.on(), joined, outside);
                }
                left.clear();
                left.addAll(joined);
            }
        }

        private void judgeArguments(Scope scope, Expression expression, List<Source> visible, Set<String> outside) {
            List<Column> columns = new ArrayList<>();
            columnsOutsideQueries(expression, columns);
            for (Column column : columns) {
                judgeColumn(scope, column, outside, name -> visible.isEmpty()
                        ? bareColumnKnown(scope.parent().orElse(null), name) : knownAmong(visible, name));
            }
        }

        // 안쪽 질의의 컬럼은 그 질의의 것이다 — 이 블록의 소스로 판정하면 틀린다.
        private static void columnsOutsideQueries(Expression node, List<Column> into) {
            if (node instanceof Column column) {
                into.add(column);
                return;
            }
            if (node == null || node instanceof Select || node instanceof SetOperation) {
                return;
            }
            for (Expression child : node.children()) {
                columnsOutsideQueries(child, into);
            }
        }

        private void addSource(Expression node, List<Source> into) {
            Source source = sourceByNode.get(node);
            if (source != null) {
                into.add(source);
            }
        }

        /**
         * 한정자 없는 컬럼은 그 이름을 정할 수 있는 가장 안쪽 블록(소스가 있는 블록)에서 판정한다. 그 블록의 semantic 테이블 중
         * 어느 하나라도 그 컬럼을 가지면 통과(둘 이상이면 DB 가 가른다), 문장이 정의한 소스가 그 이름을 낼 수 있어도 통과다.
         *
         * <p>함정: 그 블록에서 못 찾았다고 바깥 블록으로 넘어가면 안 된다 — 안쪽 테이블에 그 이름의 숨긴 물리 컬럼이 있으면 DB 는
         * 그것을 읽는다. 바깥 테이블의 컬럼은 한정자로 쓰게 한다.
         */
        private boolean bareColumnKnown(Scope scope, String name) {
            for (Scope at = scope; at != null; at = at.parent().orElse(null)) {
                List<Source> sources = sourcesByScope.get(at);
                if (sources == null || sources.isEmpty()) {
                    continue;
                }
                return knownAmong(sources, name);
            }
            return true;
        }

        /** 소스 중 어느 하나가 그 이름을 semantic 컬럼으로 갖거나 낼 수 있는가. 소스가 없으면 판정할 것이 없다. */
        private boolean knownAmong(List<Source> sources, String name) {
            if (sources.isEmpty()) {
                return true;
            }
            boolean other = false;
            for (Source source : sources) {
                if (source.kind() == Kind.OUTSIDE || (source.kind() == Kind.SEMANTIC && allHave(source, name))) {
                    return true;
                }
                if (source.kind() == Kind.OTHER) {
                    Set<String> names = outputsOf(source);
                    other |= names == null || names.contains(lower(name));
                }
            }
            return other;
        }

        /**
         * 관계 경로를 판정했으면 참 — 거짓이면 평범한 한정 컬럼이라 기존 판정에 맡긴다. 경로는 FROM 이 세운 이름(별칭·객체 이름)에서,
         * 그 이름으로 시작하지 않으면 그 블록의 FROM 객체에서 출발한다. 칸마다 그 관계를 맡은 lookup field 가 지금 객체의 semantic
         * 컬럼이어야 하고, 그 관계가 가리키는 객체가 semantic table 이어야 하며, 마지막 칸은 그 table 의 semantic 컬럼이어야 한다.
         */
        private boolean judgedAsPath(Scope scope, Column column, Set<String> outside) {
            List<String> parts = column.path().stream().map(Identifier::name).toList();
            Source start = resolve(scope, parts.get(0));
            List<String> rest = parts;
            if (start != null) {
                rest = parts.subList(1, parts.size());
            } else {
                List<Source> own = ownSources(scope);
                if (own.size() != 1) {
                    return false;
                }
                start = own.get(0);
            }
            if (rest.size() < 2) {
                return false;
            }
            if (start.kind() != Kind.SEMANTIC) {
                return true;
            }
            String written = column.hasSpan() ? sql.substring(column.start(), column.end()) : String.join(".", parts);
            List<SchemaTable> at = start.semantic();
            for (String relationship : rest.subList(0, rest.size() - 1)) {
                List<SchemaTable> next = new ArrayList<>();
                for (SchemaTable table : at) {
                    Relationship followed = follow(table.table(), relationship);
                    if (followed == null || !table.has(followed.field()) || followed.targets().isEmpty()) {
                        outside.add(written);
                        return true;
                    }
                    for (String target : followed.targets()) {
                        List<SchemaTable> reached = tablesNamed(target);
                        if (reached.isEmpty()) {
                            outside.add(written);
                            return true;
                        }
                        next.addAll(reached);
                    }
                }
                at = next;
            }
            String field = rest.get(rest.size() - 1);
            if (at.isEmpty() || !at.stream().allMatch(table -> table.has(field))) {
                outside.add(written);
            }
            return true;
        }

        // 따라갈 길이 없거나 읽다 실패하면 따라가지 못한 것이다 — 없으면 밖으로, 실패면 판정 불가로 거부한다.
        private Relationship follow(String object, String relationship) {
            if (relationships == null) {
                return null;
            }
            try {
                return relationships.of(object, relationship);
            } catch (RuntimeException e) {
                relationshipsUnreadable = true;
                return null;
            }
        }

        private List<Source> ownSources(Scope scope) {
            for (Scope at = scope; at != null; at = at.parent().orElse(null)) {
                List<Source> sources = sourcesByScope.get(at);
                if (sources != null && !sources.isEmpty()) {
                    return sources;
                }
            }
            return List.of();
        }

        private List<SchemaTable> tablesNamed(String physical) {
            List<SchemaTable> out = new ArrayList<>();
            for (SchemaTable candidate : tables) {
                if (sameName(candidate.table(), physical, false) && onTarget(candidate)) {
                    out.add(candidate);
                }
            }
            return out;
        }

        /** ORDER BY·GROUP BY·HAVING·QUALIFY 에서 같은 블록의 SELECT 별칭을 부른 자리인가. */
        private static boolean namesSelectAlias(Column column, Select select, String name) {
            return column.findAncestor(Select.class).orElse(null) == select
                    && AstNodes.aliasableClauseOf(column) != null
                    && AstNodes.projectionAlias(select, name) != null;
        }

        private Source resolve(Scope scope, String qualifier) {
            String key = lower(qualifier);
            for (Scope at = scope; at != null; at = at.parent().orElse(null)) {
                for (Source source : sourcesByScope.getOrDefault(at, List.of())) {
                    if (key.equals(source.key())) {
                        return source;
                    }
                }
            }
            return null;
        }

        /** 같은 이름의 후보가 여럿이면(실행 소스를 모른다) 모두에 있어야 semantic 컬럼이다. */
        private static boolean allHave(Source source, String column) {
            return source.semantic().stream().allMatch(table -> table.has(column));
        }

        // -- 문장이 정의한 소스가 내보내는 이름 ------------------------------------

        /** null 이면 모른다. */
        private Set<String> outputsOf(Source source) {
            if (source.fixedOutputs() != null) {
                return source.fixedOutputs();
            }
            if (source.aliasColumns() != null) {
                return lowerSet(source.aliasColumns());
            }
            return source.definedBy() == null ? null : outputsOf(source.definedBy());
        }

        private Set<String> outputsOf(Scope scope) {
            Optional<Set<String>> known = outputs.get(scope);
            if (known != null) {
                return known.orElse(null);
            }
            if (!computing.add(scope)) {
                return null;
            }
            Set<String> found = computeOutputs(scope);
            computing.remove(scope);
            outputs.put(scope, Optional.ofNullable(found));
            return found;
        }

        private Set<String> computeOutputs(Scope scope) {
            Expression expression = scope.expression();
            if (expression instanceof SetOperation) {
                return scope.children().isEmpty() ? null : outputsOf(scope.children().get(0));
            }
            if (!(expression instanceof Select select)) {
                return null;
            }
            Set<String> out = new LinkedHashSet<>();
            for (Expression projection : select.projections()) {
                if (projection instanceof Alias alias) {
                    if (alias.node("alias") instanceof Identifier id && id.name() != null) {
                        out.add(lower(id.name()));
                    }
                } else if (projection instanceof Column column && column.identifier() != null) {
                    out.add(lower(column.name()));
                } else if (projection instanceof Column column) {
                    Source source = resolve(scope, column.qualifier() == null ? "" : column.qualifier());
                    if (!addOutputs(source, out)) {
                        return null;
                    }
                } else if (projection instanceof Star) {
                    for (Source source : sourcesByScope.getOrDefault(scope, List.of())) {
                        if (!addOutputs(source, out)) {
                            return null;
                        }
                    }
                }
            }
            return out;
        }

        private boolean addOutputs(Source source, Set<String> into) {
            if (source == null || source.kind() == Kind.OUTSIDE) {
                return false;
            }
            if (source.kind() == Kind.SEMANTIC) {
                // 펴기 뒤에는 semantic 컬럼만 나온다 — 열 투영 뷰가 씌워져도 그 부분집합이다.
                for (SchemaTable table : source.semantic()) {
                    table.physicalColumns().forEach(column -> into.add(lower(column)));
                }
                return true;
            }
            Set<String> names = outputsOf(source);
            if (names == null) {
                return false;
            }
            into.addAll(names);
            return true;
        }

        // -- 별표 펴기 ------------------------------------------------------

        /**
         * 열 투영 뷰가 씌워질 테이블은 펴지 않는다 — 뷰가 이미 semantic 컬럼으로 좁히고, 그 요청자에게 가린 열까지 펴면 열 권한
         * 판정이 그 열을 짚었다고 거부한다.
         */
        private Verdict expandStars() {
            SqlRewrite rewrite = SqlRewrite.of(sql);
            List<Spelled> spelled = new ArrayList<>();
            for (Map.Entry<Scope, List<Source>> entry : sourcesByScope.entrySet()) {
                Scope scope = entry.getKey();
                for (Expression projection : ((Select) scope.expression()).projections()) {
                    if (projection instanceof Star star) {
                        if (!star.args().isEmpty()) {
                            return new Verdict(sql, null, STAR_MODIFIERS);
                        }
                        Expansion expansion = expandBare(entry.getValue());
                        if (expansion.problem() != null) {
                            return expansion.problem();
                        }
                        if (expansion.text() != null) {
                            if (!star.hasSpan()) {
                                return new Verdict(sql, null, UNREADABLE);
                            }
                            rewrite.replace(star, expansion.text());
                            spelled.add(new Spelled(sql.substring(star.start(), star.end()), expansion.text(),
                                    expansion.tables()));
                        }
                    } else if (projection instanceof Column column && column.node("this") instanceof Star star) {
                        if (!star.args().isEmpty()) {
                            return new Verdict(sql, null, STAR_MODIFIERS);
                        }
                        Source source = column.qualifier() == null ? null : resolve(scope, column.qualifier());
                        if (source == null || source.kind() != Kind.SEMANTIC || allProjected(source)) {
                            continue;
                        }
                        int start = qualifierStart(column);
                        if (start < 0 || !star.hasSpan()) {
                            return new Verdict(sql, null, UNREADABLE);
                        }
                        List<String> columns = columnsOf(source);
                        if (columns.isEmpty()) {
                            return columnRefusal(List.of(sql.substring(start, star.end())));
                        }
                        String prefix = sql.substring(start, star.start());
                        String spelledColumns = String.join(", ", columns.stream().map(c -> prefix + c).toList());
                        rewrite.replaceRange(start, star.end(), spelledColumns);
                        spelled.add(new Spelled(sql.substring(start, star.end()), spelledColumns,
                                semanticName(source)));
                    }
                }
            }
            return rewrite.isEmpty() ? Verdict.pass(sql)
                    : new Verdict(rewrite.apply(), null, null, List.copyOf(spelled));
        }

        private record Expansion(String text, String tables, Verdict problem) {

            Expansion(String text, Verdict problem) {
                this(text, null, problem);
            }
        }

        private Expansion expandBare(List<Source> sources) {
            if (sources.isEmpty()) {
                return new Expansion(null, null);
            }
            boolean single = sources.size() == 1;
            boolean expands = false;
            List<String> parts = new ArrayList<>();
            Set<String> tables = new LinkedHashSet<>();
            for (Source source : sources) {
                if (source.kind() == Kind.SEMANTIC && !allProjected(source)) {
                    for (String column : columnsOf(source)) {
                        parts.add(single ? column : source.writtenKey() + "." + column);
                    }
                    expands = true;
                    tables.add(semanticName(source));
                } else if (!single) {
                    if (source.writtenKey() == null) {
                        return new Expansion(null, new Verdict(sql, null, UNNAMED_SOURCE));
                    }
                    parts.add(source.writtenKey() + ".*");
                }
            }
            if (!expands) {
                return new Expansion(null, null);
            }
            if (parts.isEmpty()) {
                return new Expansion(null, columnRefusal(List.of("*")));
            }
            return new Expansion(String.join(", ", parts), String.join(", ", tables), null);
        }

        private static String semanticName(Source source) {
            SchemaTable first = source.semantic().get(0);
            return first.name() != null ? first.name() : first.table();
        }

        private static boolean allProjected(Source source) {
            return source.semantic().stream().allMatch(SchemaTable::projected);
        }

        /** 후보가 여럿이면 모두에 있는 컬럼만, 첫 후보의 순서로. */
        private static List<String> columnsOf(Source source) {
            List<String> columns = new ArrayList<>(source.semantic().get(0).physicalColumns());
            for (SchemaTable other : source.semantic().subList(1, source.semantic().size())) {
                columns.removeIf(column -> !other.has(column));
            }
            return columns;
        }

        private static int qualifierStart(Column column) {
            int start = -1;
            for (String key : List.of("catalog", "db", "table")) {
                if (column.node(key) instanceof Identifier part && part.hasSpan()) {
                    start = start < 0 ? part.start() : Math.min(start, part.start());
                }
            }
            return start;
        }

        // -- 원문 ----------------------------------------------------------

        private String text(Identifier identifier) {
            return identifier.hasSpan() ? sql.substring(identifier.start(), identifier.end()) : identifier.name();
        }

        /** 수식({@code EXCEPT} 등)까지 포함한, 원문에 쓰인 {@code t.*}. */
        private String starText(Column column) {
            int start = qualifierStart(column);
            Expression star = column.node("this");
            return start < 0 || !star.hasSpan() ? column.qualifier() + ".*" : sql.substring(start, star.end());
        }

        private String aliasText(Expression alias) {
            if (alias instanceof TableAlias tableAlias && tableAlias.node("this") instanceof Identifier id) {
                return text(id);
            }
            return null;
        }

        /** schema·catalog 한정자까지 포함한, 원문에 쓰인 테이블 이름. 별칭은 뺀다. */
        private String tableText(Table table) {
            Identifier name = table.identifier();
            if (name == null || !name.hasSpan()) {
                return table.name();
            }
            int start = name.start();
            for (String key : List.of("catalog", "db")) {
                if (table.node(key) instanceof Identifier part && part.hasSpan()) {
                    start = Math.min(start, part.start());
                }
            }
            return sql.substring(start, name.end());
        }
    }

    // -- manifest ---------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static List<SchemaTable> semanticTables(Map<String, Object> manifest, RequestAttributes attributes) {
        List<SchemaTable> out = new ArrayList<>();
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return out;
        }
        RequestAttributes attrs = attributes != null ? attributes : RequestAttributes.empty();
        for (Object entry : semanticTables) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> semanticTable = (Map<String, Object>) raw;
            String name = blank(semanticTable.get("name"));
            Map<String, Object> relation = semanticTable.get("node_relation") instanceof Map<?, ?> nr
                    ? (Map<String, Object>) nr : Map.of();
            String table = blank(relation.get("alias"));
            if (table == null) {
                table = name;
            }
            if (table == null) {
                continue;
            }
            Set<String> columns = new HashSet<>();
            List<String> physical = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            List<String> semanticNames = new ArrayList<>();
            for (Map<String, Object> semanticColumn : ManifestColumns.active(semanticTable)) {
                String semanticColumnName = blank(semanticColumn.get("name"));
                String physicalColumn = physicalColumn(semanticColumn);
                if (physicalColumn == null) {
                    continue;
                }
                columns.add(lower(physicalColumn));
                if (semanticColumnName != null) {
                    semanticNames.add(lower(semanticColumnName));
                }
                if (seen.add(lower(physicalColumn))) {
                    physical.add(physicalColumn);
                }
            }
            // 내려간 열의 물리 이름은 그 열이다 — 재작성이 그 이름을 같은 이름의 semantic 이름으로 바꾸지 않고 두므로(SL-A1),
            // 여기서 semantic 이름으로 받아 주면 숨긴 열이 그대로 실행된다.
            Set<String> inactivePhysical = new HashSet<>();
            for (Map<String, Object> semanticColumn : ManifestColumns.inactive(semanticTable)) {
                String physicalColumn = physicalColumn(semanticColumn);
                if (physicalColumn != null && !columns.contains(lower(physicalColumn))) {
                    inactivePhysical.add(lower(physicalColumn));
                }
            }
            for (String semanticName : semanticNames) {
                if (!inactivePhysical.contains(semanticName)) {
                    columns.add(semanticName);
                }
            }
            Object sourceId = semanticTable.get("universe_source_id");
            out.add(new SchemaTable(name, table, blank(relation.get("schema_name")), blank(relation.get("database")),
                    sourceId == null ? null : String.valueOf(sourceId), columns, physical,
                    projects(semanticTable, attrs)));
        }
        return out;
    }

    private static String physicalColumn(Map<String, Object> semanticColumn) {
        String column = blank(semanticColumn.get("column"));
        return column != null ? column : blank(semanticColumn.get("name"));
    }

    /** 이 요청자에게 열 투영 뷰가 씌워지는가 — 조건 없는 열 규칙, 또는 조건이 참이 아닌 막을 열 규칙이 있다. */
    private static boolean projects(Map<String, Object> semanticTable, RequestAttributes attributes) {
        List<?> rules = AccessRuleType.rulesOf(semanticTable);
        if (rules == null) {
            return false;
        }
        for (Object entry : rules) {
            if (!(entry instanceof Map<?, ?> rule)
                    || !AccessRuleType.COLUMN.token().equalsIgnoreCase(String.valueOf(rule.get("type")))) {
                continue;
            }
            String condition = blank(rule.get("condition"));
            if (condition == null || !AccessDenial.isTrue(condition, attributes)) {
                return true;
            }
        }
        return false;
    }

    // -- 작은 것들 ----------------------------------------------------------

    private static Expression unwrap(Expression node) {
        Expression at = node;
        while (at instanceof Subquery) {
            at = at.node("this");
        }
        return at;
    }

    private static List<String> aliasColumns(TableAlias alias) {
        return identifierNames(alias.list("columns"));
    }

    private static List<String> identifierNames(List<Expression> columns) {
        if (columns.isEmpty()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (Expression column : columns) {
            if (column instanceof Identifier id && id.name() != null) {
                out.add(id.name());
            }
        }
        return out;
    }

    private static boolean sameName(String stored, String written, boolean quoted) {
        return stored != null && written != null && (quoted ? stored.equals(written) : stored.equalsIgnoreCase(written));
    }

    private static String identifierName(Expression node) {
        return node instanceof Identifier identifier ? identifier.name() : null;
    }

    private static String quoted(List<String> names) {
        return String.join(", ", names.stream().map(name -> "'" + name + "'").toList());
    }

    private static Set<String> lowerSet(List<String> names) {
        Set<String> out = new LinkedHashSet<>();
        names.forEach(name -> out.add(lower(name)));
        return out;
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static String blank(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }
}
