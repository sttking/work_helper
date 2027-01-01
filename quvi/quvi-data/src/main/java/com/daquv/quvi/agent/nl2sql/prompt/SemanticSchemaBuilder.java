package com.daquv.quvi.agent.nl2sql.prompt;

import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * NL2SQL 프롬프트/도구의 <b>schema detail view</b> — 선택된 semantic table 안의 semantic column 과 관련
 * expression을 JSON 트리로 빌드한다. {@link SemanticCatalogBuilder}(semantic table catalog view)와 짝.
 *
 * <p>동일 포맷이 두 경로에서 쓰인다:
 * <ol>
 *   <li>{@code GetTableSchema} tool 응답 (런타임 호출)</li>
 *   <li>SQL_AGENT 프롬프트의 {@code {table_schema}} 치환 (시스템 프롬프트 시점)</li>
 * </ol>
 *
 * <p>응답은 <b>묶음(group) 축</b>이다. 묶음 = 한 문장에 함께 넣을 수 있는 table 들이고,
 * {@code {dialect, tables:[{name, physical?, columns:[{name,physical?,type,description}]}], expressions, joins}} 형태다.
 * {@code physical} 은 physical 이름이 semantic 이름과 다를 때만 실리고, 넘겨받은 manifest 에서만 만든다 — 호출자가
 * 거부 table·열 제한을 반영한 manifest 를 넘겨야 가린 이름이 새지 않는다. 소스 좌표는 어느 경우에도 싣지 않는다.
 * 묶음이 둘 이상이면 {@code {groups: [group, ...]}}, 하나면 그 묶음을 언랩해 그대로 낸다
 * (소스 하나짜리 배포에 없는 겹을 만들지 않는다 — 두 shape 은 {@link #groupsOf} 로 흡수).
 *
 * <p><b>묶음의 근거는 binding 이지 dialect 가 아니다.</b> dialect 로 묶으면 "한 문장에 넣어도 된다"로
 * 읽히는데 dialect 가 같아도 물리 소스가 다르면 거짓이다. 반대로 dialect 는 묶음의 함수라
 * (binding → DbSource → dialect) table 마다 싣지 않고 묶음에 한 번 싣는다. expression·join 도
 * 자기 묶음 안에 산다 — {@code expr} 은 특정 dialect 로 쓰인 fragment 라 그 dialect 를 아는 자리에
 * 실려야 하고, 소스를 가로지르는 {@code expr} 은 저장 시점에 거부되므로 항상 한 묶음에 속한다.
 *
 * <p><b>묶음은 정체를 말하지 않는다</b> — 이름도 접속 좌표도 담지 않는 익명이다. 노출되는 사실은
 * "이것들이 함께 읽히는가" 하나뿐이고, 그것 없이는 agent 가 추출-적재 시퀀스를 계획할 수 없다.
 *
 * <p>manifest의 semantic column 은 inactive 필터({@code SlVersionSerializer.serializeTable})를 통과한 INCLUDED만 등장하므로
 * columns에 그대로 추가한다. expressions는 expr 본문에 요청 semantic table 의 <b>scope 토큰</b>(semantic column 논리명 +
 * 물리 column + semantic table 이름 + 물리 tableName)이 word-boundary substring으로 등장하는 것만 포함 (dedup by name).
 * expression identity = expr (name/label 폐기). {@code SemanticExpression} 엔티티 참고.
 *
 * <p><b>expression 의 토큰 매칭은 권위 있는 scope 가 아니라 느슨한 1차 후보 추림(prefilter)이다.</b>
 * 누락(recall)을 막는 게 목적이라 식별자를 넓게 잡고(논리명·물리명·테이블명 모두), 정밀한 cross-table
 * drop 은 {@code ExpressionScopeResolver}(SQL 분석 references, 별칭 해소 포함)에 일임한다 —
 * {@code ExpressionRetrievalApplier} 참고. 과거 semantic column 논리명만 매칭하던 시절에는 (1) semantic column 이
 * wrapper 논리명을 갖고 expr 이 물리 컬럼명으로 작성되면, (2) {@code SELECT COUNT(*) FROM t} 처럼
 * 등록 semantic column 토큰이 본문에 없으면 — 정당한 semantic table expression 이 resolver 가 보기도 전에 누락됐다.
 *
 * <p><b>join 은 같은 matcher 를 쓰되 토큰이 좁다</b> — semantic table 이름 + 물리 tableName 만 본다.
 * expression 과 달리 join 뒤에는 정밀 scope 단계가 없어서, 넓은 토큰(공유 컬럼명)으로 끌려온 edge 를
 * 걷어낼 자리가 없기 때문이다. join edge 는 저장 시점 검증이 한정 참조를 semantic table 로 해소하므로 본문에
 * semantic table 식별자가 실려 있다.
 *
 * <p><b>join 의 묶음은 토큰이 아니라 소스로 정한다.</b> 소스가 다르면 같은 물리 tableName 이 정상이라 토큰만
 * 보면 한 소스의 조인절이 같은 이름의 물리 테이블을 든 다른 묶음에도 실린다. 그래서 본문이 가리키는 semantic table 의
 * binding 으로 먼저 거르고, 토큰은 그 묶음 안에서만 좁힌다.
 */
public final class SemanticSchemaBuilder {

    // 묶음에 방언이 없을 때 본문을 읽는 방언 — 분석기의 기본값과 같다.
    private static final String DEFAULT_DIALECT = "postgres";

    private static final Logger log = LoggerFactory.getLogger(SemanticSchemaBuilder.class);

    private SemanticSchemaBuilder() {}

    /**
     * 매니페스트와 요청 테이블 이름 리스트로부터 <b>묶음 축</b> 응답 Map 을 빌드한다.
     * tables가 null/empty이면 빈 결과를 반환한다 (caller가 fallback 정책을 결정).
     */
    public static Map<String, Object> build(Map<String, Object> manifest, List<String> tables) {
        if (tables == null || tables.isEmpty()) {
            return Map.of("tables", List.of(), "expressions", List.of(), "joins", List.of());
        }
        SemanticNames names = SemanticNames.of(manifest);
        Set<String> requestedSet = new LinkedHashSet<>(resolveTableNames(names, tables));

        List<Map<String, Object>> allTables = tablesOf(manifest);

        // 묶음 = 같은 binding 에 사는 semantic table 들. 키는 유도에만 쓰고 응답에 싣지 않는다 — 묶음은 "함께
        // 읽을 수 있다"만 말하고 어느 소스인지는 말하지 않는다.
        Map<String, List<Map<String, Object>>> byBinding = new LinkedHashMap<>();
        for (Map<String, Object> semanticTable : allTables) {
            if (!requestedSet.contains((String) semanticTable.get("name"))) {
                continue;
            }
            byBinding.computeIfAbsent(bindingKey(semanticTable), k -> new ArrayList<>()).add(semanticTable);
        }
        if (byBinding.isEmpty()) {
            return Map.of("tables", List.of(), "expressions", List.of(), "joins", List.of());
        }

        List<Map<String, Object>> groups = new ArrayList<>(byBinding.size());
        for (List<Map<String, Object>> semanticTables : byBinding.values()) {
            groups.add(buildGroup(manifest, semanticTables, names));
        }
        // 묶음이 하나면 언랩한다 — 소스 하나짜리 배포의 프롬프트에 없는 겹을 만들지 않는다.
        if (groups.size() == 1) {
            return groups.get(0);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("groups", groups);
        return response;
    }

    /**
     * 요청 이름을 semantic table 이름으로 — physical 이름({@code table}·{@code schema.table})으로 물어도 그 table 이다.
     * 풀리지 않는 이름은 그대로 둔다(호출자가 unknown 으로 돌려준다). 순서를 지키고 겹치면 하나만 남긴다.
     *
     * <p>semantic 이름은 정확히 맞아야 한다 — 대소문자만 다른 이름은 풀지 않고 unknown·didYouMean 으로 돌려 바른 표기를
     * 알린다. physical 이름은 SQL 식별자처럼 대소문자를 가리지 않는다.
     */
    public static List<String> resolveTableNames(Map<String, Object> manifest, List<String> tables) {
        return resolveTableNames(SemanticNames.of(manifest), tables);
    }

    private static List<String> resolveTableNames(SemanticNames names, List<String> tables) {
        if (tables == null) {
            return null;
        }
        Set<String> out = new LinkedHashSet<>();
        for (String t : tables) {
            String resolved = names.table(t);
            boolean caseOnly = resolved != null && t != null && !resolved.equals(t.trim())
                    && resolved.equalsIgnoreCase(t.trim());
            out.add(resolved != null && !caseOnly ? resolved : t);
        }
        return new ArrayList<>(out);
    }

    /**
     * 응답을 묶음 리스트로 본다. <b>flat 응답은 묶음 하나를 언랩한 것</b>이라 자기 자신이 그 묶음이다 —
     * 소비자가 두 shape 을 분기 없이 한 경로로 다루게 한다. 반환된 Map 은 원본이라 갱신이 그대로 반영된다.
     */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> groupsOf(Map<String, Object> schema) {
        if (schema == null) {
            return List.of();
        }
        if (schema.get("groups") instanceof List<?> groups) {
            return (List<Map<String, Object>>) groups;
        }
        return List.of(schema);
    }

    /** @param semanticTables 한 binding 에 사는 semantic table 들 — 비어 있지 않아야 한다 */
    private static Map<String, Object> buildGroup(Map<String, Object> manifest,
                                                  List<Map<String, Object>> semanticTables, SemanticNames names) {
        List<Map<String, Object>> resultTables = new ArrayList<>(semanticTables.size());
        String dialect = null;
        for (Map<String, Object> semanticTable : semanticTables) {
            String semanticTableName = (String) semanticTable.get("name");
            // dialect 는 묶음의 함수다(binding → DbSource → dialect). 한 묶음 안에서 갈리면
            // manifest 버그이므로 첫 값을 쓰고 로그만 남긴다 — 던지면 프롬프트 빌드가 통째로
            // fail-soft 로 떨어져 스키마가 빈 객체가 된다.
            if (semanticTable.get("dialect") instanceof String d && !d.isBlank()) {
                if (dialect == null) {
                    dialect = d;
                } else if (!dialect.equals(d)) {
                    log.warn("[SemanticSchemaBuilder] 한 묶음 안에서 dialect 가 갈린다 — table='{}', {} vs {}",
                            semanticTableName, dialect, d);
                }
            }

            List<Map<String, Object>> columns = columnsOf(semanticTable, names);
            log.debug("[SemanticSchemaBuilder] table='{}' — columns={}", semanticTableName, columns.size());

            Map<String, Object> table = new LinkedHashMap<>();
            table.put("name", semanticTableName);
            String physical = names.physicalTable(semanticTableName);
            if (physical != null) {
                table.put("physical", physical);
            }
            table.put("columns", columns);
            resultTables.add(table);
        }

        // 토큰은 한 번만 만든다 — expression 은 넓은 벌, join 은 좁은 벌을 같은 순회에서 얻는다.
        ScopeTokens tokens = tokensOf(semanticTables);

        Map<String, Object> group = new LinkedHashMap<>();
        group.put("dialect", dialect);
        group.put("tables", resultTables);
        group.put("expressions", filterExpressions(manifest, tokens.allTokens(), dialect));
        group.put("joins", collectEdges(manifest, tokens.tableTokens(), Set.of(bindingKey(semanticTables.get(0)))));
        return group;
    }

    /**
     * 묶음 유도 키. manifest 가 좌표를 안 실은 경우엔 전부 한 묶음으로 떨어져 flat 이 된다.
     * Integer/Long 파싱 차이가 묶음을 쪼개지 않도록 문자열로 정규화한다.
     */
    static String bindingKey(Map<String, Object> semanticTable) {
        Object key = semanticTable.get("universe_source_id");
        return key == null ? "" : String.valueOf(key);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> columnsOf(Map<String, Object> semanticTable, SemanticNames names) {
        List<Map<String, Object>> elements = (List<Map<String, Object>>) semanticTable.getOrDefault(
                "columns", List.of());
        String semanticTableName = (String) semanticTable.get("name");
        List<Map<String, Object>> columns = new ArrayList<>(elements.size());
        for (Map<String, Object> el : elements) {
            String semanticColumnName = (String) el.get("name");
            if (semanticColumnName == null) continue;
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("name", semanticColumnName);
            String physical = names.physicalColumn(semanticTableName, semanticColumnName);
            if (physical != null) {
                col.put("physical", physical);
            }
            col.put("type", el.get("type"));
            col.put("description", el.get("description"));
            columns.add(col);
        }
        return columns;
    }

    /**
     * 선택 semantic table 들의 scope 토큰 두 벌.
     *
     * @param tableTokens semantic table 이름 + 물리 tableName. join 귀속 판정의 근거 — 이름이 아니라 컬럼명으로
     *                    귀속시키면 공유 컬럼(cust_no 류) 하나로 남의 조인절이 통째로 딸려온다
     * @param allTokens   위에 semantic column 논리명 + 물리 column 을 더한 벌. expression prefilter 가 쓴다
     */
    private record ScopeTokens(Set<String> tableTokens, Set<String> allTokens) {}

    /**
     * prefilter scope 토큰 — 누락(recall) 방지용으로 넓게 잡는다. 정밀 cross-table drop 은
     * {@code ExpressionScopeResolver} 가 한다. (1) semantic column 논리명 + 물리 column 둘 다(논리명만 매칭하면
     * expr 이 물리 컬럼명으로 작성된 그 semantic table expression 을 놓침), (2) semantic table 이름 + 물리 tableName
     * (SELECT COUNT(*) FROM t 처럼 semantic column 토큰이 본문에 없어도 FROM semantic table 만으로 통과시켜야 함).
     */
    @SuppressWarnings("unchecked")
    private static ScopeTokens tokensOf(List<Map<String, Object>> semanticTables) {
        Set<String> tableTokens = new LinkedHashSet<>();
        Set<String> allTokens = new LinkedHashSet<>();
        for (Map<String, Object> semanticTable : semanticTables) {
            String semanticTableName = (String) semanticTable.get("name");
            if (semanticTableName != null && !semanticTableName.isBlank()) {
                tableTokens.add(semanticTableName);
                allTokens.add(semanticTableName);
            }
            // node_relation.alias = 물리 tableName (SlVersionSerializer.serializeTable)
            if (semanticTable.get("node_relation") instanceof Map<?, ?> nr) {
                Object alias = ((Map<String, Object>) nr).get("alias");
                if (alias instanceof String a && !a.isBlank()) {
                    tableTokens.add(a);
                    allTokens.add(a);
                }
            }
            List<Map<String, Object>> elements = (List<Map<String, Object>>) semanticTable.getOrDefault(
                    "columns", List.of());
            for (Map<String, Object> el : elements) {
                if (el.get("name") instanceof String n && !n.isBlank()) allTokens.add(n);
                if (el.get("column") instanceof String pc && !pc.isBlank()) allTokens.add(pc);
            }
        }
        return new ScopeTokens(tableTokens, allTokens);
    }

    /**
     * 요청 이름을 manifest 의 semantic table 로 풀어 토큰을 만든다.
     *
     * <p><b>계약</b>: 이름이 어느 semantic table 로도 안 풀리면 그 <b>이름 원문</b>을 토큰으로 쓴다 — 이 함수의
     * 호출자는 이름만 알고(semantic table map 을 안 들고) 부를 수 있어야 하고, manifest 가 semantic table 을 안 실은
     * 입력에서도 이름 기준 필터가 성립해야 한다.
     */
    private static Set<String> joinTokensOf(Map<String, Object> manifest, List<String> tables) {
        List<Map<String, Object>> allTables = tablesOf(manifest);
        Set<String> tokens = new LinkedHashSet<>();
        for (String requested : tables) {
            if (requested == null || requested.isBlank()) continue;
            List<Map<String, Object>> matched = new ArrayList<>(1);
            for (Map<String, Object> semanticTable : allTables) {
                if (requested.equals(semanticTable.get("name"))) matched.add(semanticTable);
            }
            if (matched.isEmpty()) {
                tokens.add(requested);
                continue;
            }
            tokens.addAll(tokensOf(matched).tableTokens());
        }
        return tokens;
    }

    /**
     * 매니페스트의 expression 을 semantic table 단위로 prefilter 해 {@code {expr, description}} 리스트로 반환.
     * dedup by name.
     *
     * <p>{@link #build} 가 묶음별로 쓰는 것과 같은 필터를 <b>평평한 리스트가 필요한 소비자</b>에게
     * 노출한다 — manifest-for-sql 이 그렇다. 그쪽이 {@code build} 의 반환값에서
     * 빌려 쓰면 응답 shape 변경에 딸려 깨진다.
     */
    public static List<Map<String, Object>> filterExpressionsByTables(Map<String, Object> manifest,
                                                                      List<String> semanticTableNames) {
        if (manifest == null || semanticTableNames == null || semanticTableNames.isEmpty()) {
            return List.of();
        }
        Set<String> requestedSet = new LinkedHashSet<>(semanticTableNames);
        List<Map<String, Object>> allTables = tablesOf(manifest);
        List<Map<String, Object>> semanticTables = new ArrayList<>();
        for (Map<String, Object> semanticTable : allTables) {
            if (requestedSet.contains((String) semanticTable.get("name"))) semanticTables.add(semanticTable);
        }
        return filterExpressions(manifest, tokensOf(semanticTables).allTokens(), null);
    }

    /**
     * 범위 테이블을 쓰는 expression 에 더해, 그것이 {@code EXPRESSION('name')} 으로 부르는 것과 그것을 부르는 것까지 —
     * 본문에 테이블이 없는 목록도, 테이블을 직접 쓰지 않고 부르기만 하는 조건도 같은 테이블의 질의에 필요하다.
     *
     * @param dialect 본문을 읽을 방언. null 이면 기본 방언
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> filterExpressions(Map<String, Object> manifest,
                                                               Set<String> scopeTokens, String dialect) {
        List<Map<String, Object>> allExpressions = (List<Map<String, Object>>) manifest.getOrDefault(
                "expressions", List.of());
        Dialect readAs = readAs(dialect);
        Map<String, Set<String>> calls = new LinkedHashMap<>();
        Map<String, String> bodies = new LinkedHashMap<>();
        Set<String> included = new LinkedHashSet<>();
        for (Map<String, Object> expr : allExpressions) {
            if (!(expr.get("expr") instanceof String exprBody)) continue;
            String key = keyOf(expr, exprBody);
            calls.put(key, ExpressionCallGraph.calledNames(exprBody, readAs));
            bodies.putIfAbsent(key, exprBody);
            if (referencesAnyToken(exprBody, scopeTokens)) included.add(key);
        }
        widen(calls, included);

        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();
        for (Map<String, Object> expr : allExpressions) {
            if (!(expr.get("expr") instanceof String exprBody)) continue;
            String key = keyOf(expr, exprBody);
            if (!included.contains(key) || !seenKeys.add(key)) continue;

            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", expr.get("name"));
            e.put("expr", exprBody);
            if (Boolean.TRUE.equals(expr.get("referenceable")) && expr.get("name") instanceof String name) {
                ExpressionCalls.Classified shape = ExpressionCalls.classify(exprBody, readAs);
                if (shape.valid()) {
                    e.put("shape", shape.shape().name().toLowerCase(Locale.ROOT));
                    e.put("call", shape.shape() == ExpressionCalls.Shape.LIST
                            ? "column IN (EXPRESSION('" + name + "'))"
                            : "EXPRESSION('" + name + "')");
                    Set<String> needed = tablesNeeded(key, calls, bodies, manifest, readAs);
                    if (!needed.isEmpty()) e.put("tables", new ArrayList<>(needed));
                }
            }
            result.add(e);
        }
        return result;
    }

    /**
     * {@code kept} 에서 호출을 따라 양방향으로 끝까지 넓힌 것 — {@code pool}(이 묶음의 expression) 안에서, 그 순서대로.
     * 넓어진 것이 없으면 {@code kept} 를 그대로(같은 reference) 돌려준다. {@code kept} 는 {@code pool} 의 부분이어야 한다.
     *
     * @param dialect 본문을 읽을 방언. null 이면 기본 방언
     */
    public static List<Map<String, Object>> widenAlongCalls(List<Map<String, Object>> pool,
                                                            List<Map<String, Object>> kept, String dialect) {
        Dialect readAs = readAs(dialect);
        Map<String, Set<String>> calls = new LinkedHashMap<>();
        for (Map<String, Object> expr : pool) {
            if (expr.get("expr") instanceof String exprBody) {
                calls.putIfAbsent(keyOf(expr, exprBody), ExpressionCallGraph.calledNames(exprBody, readAs));
            }
        }
        Set<String> included = new LinkedHashSet<>();
        for (Map<String, Object> expr : kept) {
            if (expr.get("expr") instanceof String exprBody) included.add(keyOf(expr, exprBody));
        }
        int before = included.size();
        widen(calls, included);
        if (included.size() == before) return kept;
        List<Map<String, Object>> widened = new ArrayList<>(included.size());
        for (Map<String, Object> expr : pool) {
            if (expr.get("expr") instanceof String exprBody && included.contains(keyOf(expr, exprBody))) {
                widened.add(expr);
            }
        }
        return widened;
    }

    private static void widen(Map<String, Set<String>> calls, Set<String> included) {
        boolean grew = !included.isEmpty();
        while (grew) {
            grew = false;
            for (Map.Entry<String, Set<String>> entry : calls.entrySet()) {
                boolean callsIncluded = entry.getValue().stream().anyMatch(included::contains);
                boolean calledByIncluded = included.stream()
                        .anyMatch(i -> calls.getOrDefault(i, Set.of()).contains(entry.getKey()));
                if ((callsIncluded || calledByIncluded) && included.add(entry.getKey())) grew = true;
            }
        }
    }

    private static Dialect readAs(String dialect) {
        return Dialect.of(dialect != null && Dialect.supports(dialect) ? dialect : DEFAULT_DIALECT);
    }

    /**
     * 부르는 SQL 의 FROM·JOIN 에 있어야 하는 테이블 — 안쪽 호출의 본문까지 펴서 함께 바꿔 넣으므로 그 테이블도 든다.
     * 본문이 물리 이름으로 썼어도 agent 가 보는 semantic table 이름으로 낸다(펴는 쪽과 같은 해소). semantic table 로 풀리지 않으면 쓰인 그대로.
     */
    private static Set<String> tablesNeeded(String key, Map<String, Set<String>> calls, Map<String, String> bodies,
                                            Map<String, Object> manifest, Dialect readAs) {
        Set<String> qualifiers = new LinkedHashSet<>();
        Set<String> visited = new LinkedHashSet<>();
        List<String> pending = new ArrayList<>(List.of(key));
        while (!pending.isEmpty()) {
            String next = pending.remove(0);
            if (!visited.add(next) || !bodies.containsKey(next)) continue;
            qualifiers.addAll(ExpressionCalls.boundQualifiers(bodies.get(next), readAs));
            pending.addAll(calls.getOrDefault(next, Set.of()));
        }
        Set<String> tables = new LinkedHashSet<>();
        for (String qualifier : qualifiers) tables.add(tableNameOf(manifest, qualifier));
        return tables;
    }

    // SemanticRewrite 가 본문 한정자를 semantic table 로 푸는 순서와 같다 — 이름, 대소문자를 접은 이름, 물리 테이블 이름. 하나로 정해질 때만.
    private static String tableNameOf(Map<String, Object> manifest, String qualifier) {
        List<Map<String, Object>> semanticTables = tablesOf(manifest);
        String folded = null;
        String byTable = null;
        int foldedCount = 0;
        int byTableCount = 0;
        for (Map<String, Object> semanticTable : semanticTables) {
            if (!(semanticTable.get("name") instanceof String name) || name.isBlank()) continue;
            if (name.equals(qualifier)) return name;
            if (name.equalsIgnoreCase(qualifier)) {
                folded = name;
                foldedCount++;
            }
            if (semanticTable.get("node_relation") instanceof Map<?, ?> nr && nr.get("alias") instanceof String table
                    && table.equalsIgnoreCase(qualifier)) {
                byTable = name;
                byTableCount++;
            }
        }
        if (foldedCount == 1) return folded;
        if (byTableCount == 1) return byTable;
        return qualifier;
    }

    // 호출은 이름으로 걸린다 — 이름 없는 항목(옛 manifest)은 본문이 자기 자리다.
    private static String keyOf(Map<String, Object> expr, String body) {
        return expr.get("name") instanceof String name ? name.toLowerCase(Locale.ROOT) : "\0" + body;
    }

    /**
     * 매니페스트의 join_graph edges 를 semantic table 단위로 필터링해 {@code {expr, description}} 리스트로 반환.
     * dedup by name, 순서는 edge 입력 순서.
     *
     * <p>join 은 semantic table FK 가 없어 <b>expr 본문의 토큰</b>(semantic table 이름 + 물리 tableName)으로 귀속을
     * 판정한다 — 식별자 경계 검사를 하고 대소문자를 무시하되, 문자열 리터럴·주석 안의 이름은
     * 구분하지 못한다(그 구분은 AST 가 필요하고, edge 는 두 semantic table 을 잇는 것이라 expression 의
     * scope 규칙을 그대로 쓸 수 없다).
     *
     * <p><b>함정</b>: {@code tables} 가 비면 필터가 아니라 <b>전량 통과</b>다. 선택 semantic table 이 없다는
     * 뜻으로 이 함수를 부르면 안 된다 — 호출자가 빈 리스트를 직접 낸다.
     */
    public static List<Map<String, Object>> filterJoinsByTables(Map<String, Object> manifest,
                                                                 List<String> tables) {
        if (tables == null || tables.isEmpty()) {
            return collectEdges(manifest, null, null);
        }
        return collectEdges(manifest, joinTokensOf(manifest, tables), bindingsOf(manifest, tables));
    }

    private static Set<String> bindingsOf(Map<String, Object> manifest, List<String> tables) {
        Set<String> requested = new LinkedHashSet<>(tables);
        Set<String> bindings = new LinkedHashSet<>();
        for (Map<String, Object> semanticTable : tablesOf(manifest)) {
            if (requested.contains((String) semanticTable.get("name"))) bindings.add(bindingKey(semanticTable));
        }
        return bindings;
    }

    /**
     * @param tokens   null 이면 무필터(전량). 빈 set 이면 전량 drop.
     * @param bindings null 이면 소스를 보지 않는다. 아니면 본문이 가리키는 semantic table 의 binding 이 이 안에 있는
     *                 edge 만 — 어느 semantic table 로도 풀리지 않는 본문은 소스를 모르므로 토큰 판정에 맡긴다
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> collectEdges(Map<String, Object> manifest, Set<String> tokens,
                                                          Set<String> bindings) {
        if (!(manifest.get("join_graph") instanceof Map<?, ?> joinGraph)) {
            return List.of();
        }
        Object edgesObj = joinGraph.get("edges");
        if (!(edgesObj instanceof List)) {
            return List.of();
        }
        List<Map<String, Object>> edges = (List<Map<String, Object>>) edgesObj;
        Map<String, String> bindingByName = bindings == null ? Map.of() : bindingByName(tablesOf(manifest));

        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();
        for (Map<String, Object> edge : edges) {
            Object exprObj = edge.get("expr");
            if (exprObj == null) continue;
            String expr = exprObj.toString();
            if (tokens != null && !referencesAnyToken(expr, tokens)) continue;
            if (bindings != null && !ownedByAny(expr, bindingByName, bindings)) continue;
            if (!seenKeys.add(keyOf(edge, expr))) continue;

            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", edge.get("name"));
            e.put("expr", expr);
            result.add(e);
        }
        return result;
    }

    /**
     * 본문 속 이름(소문자) → 그 이름이 가리키는 semantic table 의 binding. 저장 시점 관문
     * ({@code SemanticIdentityHelper.tableIndex})과 같은 규칙이다 — 논리 이름이 이기고, 물리 tableName 은 그 이름을 든
     * semantic table 이 한 소스에만 있을 때만 답한다. 소스 둘에 걸린 물리명은 어느 소스로도 풀지 않는다.
     */
    private static Map<String, String> bindingByName(List<Map<String, Object>> allTables) {
        Map<String, Set<String>> byName = new LinkedHashMap<>();
        Map<String, Set<String>> byTable = new LinkedHashMap<>();
        for (Map<String, Object> semanticTable : allTables) {
            String binding = bindingKey(semanticTable);
            if (semanticTable.get("name") instanceof String n && !n.isBlank()) {
                byName.computeIfAbsent(n.toLowerCase(Locale.ROOT), k -> new LinkedHashSet<>()).add(binding);
            }
            if (semanticTable.get("node_relation") instanceof Map<?, ?> nr && nr.get("alias") instanceof String t
                    && !t.isBlank()) {
                byTable.computeIfAbsent(t.toLowerCase(Locale.ROOT), k -> new LinkedHashSet<>()).add(binding);
            }
        }
        Map<String, String> out = new LinkedHashMap<>();
        byName.forEach((name, owners) -> {
            if (owners.size() == 1) out.put(name, owners.iterator().next());
        });
        byTable.forEach((table, owners) -> {
            if (!byName.containsKey(table) && owners.size() == 1) out.put(table, owners.iterator().next());
        });
        return out;
    }

    private static boolean ownedByAny(String expr, Map<String, String> bindingByName, Set<String> bindings) {
        String exprLower = ExprComments.strip(expr).toLowerCase(Locale.ROOT);
        boolean resolved = false;
        for (Map.Entry<String, String> entry : bindingByName.entrySet()) {
            if (!containsToken(exprLower, entry.getKey())) continue;
            if (bindings.contains(entry.getValue())) return true;
            resolved = true;
        }
        return !resolved;
    }

    /**
     * {@code names} 의 semantic table 과, 그 semantic table 을 이름이나 물리 테이블로 부르는 join edge·expression 을 뺀 사본.
     * semantic table 만 빼면 그 semantic table 을 잇는 조인절과 식이 남아 agent 가 그 semantic table 을 다시 끌어온다.
     *
     * <p>남는 semantic table 도 쓰는 토큰(같은 물리 테이블명을 다른 schema 에 둔 semantic table)은 판정에서 뺀다 — 그 토큰으로
     * 걸면 보이는 semantic table 의 join 까지 사라진다. 빠뜨린 것은 실행 전 판정이 다시 막는다.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> withoutTables(Map<String, Object> manifest, Set<String> names) {
        if (manifest == null || names == null || names.isEmpty()
                || !(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return manifest;
        }
        List<Object> kept = new ArrayList<>();
        List<Map<String, Object>> removed = new ArrayList<>();
        List<Map<String, Object>> remaining = new ArrayList<>();
        for (Object entry : semanticTables) {
            Map<String, Object> semanticTable = entry instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
            Object name = semanticTable != null ? semanticTable.get("name") : null;
            if (name != null && names.contains(name.toString())) {
                removed.add(semanticTable);
            } else {
                kept.add(entry);
                if (semanticTable != null) remaining.add(semanticTable);
            }
        }
        if (removed.isEmpty()) {
            return manifest;
        }
        Set<String> tokens = new LinkedHashSet<>(tokensOf(removed).tableTokens());
        Set<String> shared = new LinkedHashSet<>();
        for (String t : tokensOf(remaining).tableTokens()) shared.add(t.toLowerCase(Locale.ROOT));
        tokens.removeIf(t -> shared.contains(t.toLowerCase(Locale.ROOT)));

        Map<String, Object> narrowed = new LinkedHashMap<>(manifest);
        narrowed.put("semantic_tables", kept);
        if (manifest.get("expressions") instanceof List<?> expressions) {
            narrowed.put("expressions", withoutReferencing(expressions, tokens));
        }
        if (manifest.get("join_graph") instanceof Map<?, ?> joinGraph
                && joinGraph.get("edges") instanceof List<?> edges) {
            Map<String, Object> graph = new LinkedHashMap<>((Map<String, Object>) joinGraph);
            graph.put("edges", withoutReferencing(edges, tokens));
            narrowed.put("join_graph", graph);
        }
        return narrowed;
    }

    private static List<Object> withoutReferencing(List<?> items, Set<String> tokens) {
        List<Object> kept = new ArrayList<>(items.size());
        for (Object item : items) {
            if (item instanceof Map<?, ?> m && m.get("expr") != null
                    && referencesAnyToken(m.get("expr").toString(), tokens)) {
                continue;
            }
            kept.add(item);
        }
        return kept;
    }

    // semantic_tables 키와 그 모양은 이 패키지에서 여기만 안다 — 메서드마다 캐스트를 다시 쓰지 말 것.
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> tablesOf(Map<String, Object> manifest) {
        Object tables = manifest.get("semantic_tables");
        return tables != null ? (List<Map<String, Object>>) tables : List.of();
    }

    /**
     * 매니페스트에서 모든 semantic table 이름 리스트를 반환. selectedTables 미지정 시 fallback 용도.
     */
    public static List<String> listAllTableNames(Map<String, Object> manifest) {
        List<Map<String, Object>> allTables = tablesOf(manifest);
        List<String> names = new ArrayList<>(allTables.size());
        for (Map<String, Object> semanticTable : allTables) {
            String name = (String) semanticTable.get("name");
            if (name != null) names.add(name);
        }
        return names;
    }

    /**
     * {@link #listAllTableNames} 중 질의 표면에 오를 수 있는 semantic table 만 — 질의 agent 가 전체 semantic table 을
     * 볼 때의 fallback 용도. 편집 소비자(quvibot·manifest-for-sql)는 이걸 쓰면 안 된다 — 가려진
     * semantic table 에 걸린 expression·join 을 agent 가 있는 줄 모른 채 같은 것을 새로 만든다.
     */
    public static List<String> listQueryableTableNames(Map<String, Object> manifest) {
        List<Map<String, Object>> allTables = tablesOf(manifest);
        List<String> names = new ArrayList<>(allTables.size());
        for (Map<String, Object> semanticTable : allTables) {
            String name = (String) semanticTable.get("name");
            if (name != null && hasQueryableColumns(semanticTable)) names.add(name);
        }
        return names;
    }

    /**
     * manifest 의 semantic column 은 INCLUDED 만 실리므로, 비어 있으면 그 table 은 SELECT 할 컬럼이 하나도
     * 없다 — 이름만 프롬프트에 남기면 agent 가 EXCLUDED/DEPRECATED 컬럼을 추측해 쓰는 원인이 된다.
     * 함정: manifest 밖(semantic table 검색·Eval Case 목록)은 {@code QueryableTables} 로 같은 판정을 한다 — 기준을 바꾸면 둘 다 바꾼다.
     */
    public static boolean hasQueryableColumns(Map<String, Object> semanticTable) {
        return semanticTable.get("columns") instanceof List<?> elements && !elements.isEmpty();
    }

    /**
     * 요청 이름 중 질의 표면에 오를 수 있는 것만 — {@link #build} 에 넘기기 <b>전에</b> 거른다.
     *
     * <p>조립 뒤에 표만 빼면 안 된다: expression·join 은 묶음의 semantic table 들에서 나오므로, 가린 표를
     * 가리키는 식이 응답에 남아 그 이름을 도로 흘린다. 목록 쪽({@code SemanticCatalogBuilder})이
     * 가려진 표 기준으로 join 을 다시 좁히는 것과 같은 이유다.
     *
     * <p>편집 소비자는 이걸 쓰면 안 된다 — 가려진 semantic table 에 걸린 expression 을 agent 가 있는 줄 모른 채
     * 같은 것을 새로 만든다.
     */
    public static List<String> retainQueryable(Map<String, Object> manifest, List<String> tables) {
        if (tables == null || tables.isEmpty()) {
            return tables;
        }
        Set<String> queryable = new LinkedHashSet<>(listQueryableTableNames(manifest));
        List<String> kept = new ArrayList<>(tables);
        kept.retainAll(queryable);
        return kept;
    }

    /**
     * SQL 조각에 식별자 하나가 <b>단어 경계로</b> 등장하는지 — SL 이 이름으로 소속을 재는 유일한 자리다.
     * 다른 곳에 같은 루프를 다시 쓰지 말 것: 경계 규칙이나 케이스 규약이 갈리면 같은 manifest 를
     * 두 표면이 다르게 읽는다.
     *
     * <p><b>매칭은 대소문자 무관(case-insensitive)이다.</b> 토큰 집합은 혼합 케이스(semantic column 논리명·물리
     * column 은 소문자, 물리 tableName 은 대문자)이고 expr 본문의 케이스 관례도 제각각이라, 정확
     * 일치로 매칭하면 케이스 한 글자 차이로 in-scope 인 것을 떨궈 recall 이 깨진다 (예: 토큰
     * {@code cmp_dvcd} vs 본문 {@code CMP_DVCD}). {@code ExpressionScopeResolver} 도 같은 소문자
     * 규약으로 판정한다.
     */
    public static boolean tokenPresent(String expr, String token) {
        if (expr == null || token == null || token.isBlank()) return false;
        // 주석 속 이름(인용)은 이 조각이 그 테이블을 쓴다는 뜻이 아니다 — 본문만 본다.
        return containsToken(ExprComments.strip(expr).toLowerCase(Locale.ROOT), token.toLowerCase(Locale.ROOT));
    }

    /**
     * expr 본문에 토큰 중 하나라도 단어 경계로 등장하는지. 정확한 dependency 추적이 아닌 substring
     * heuristic — false positive 가능 (예: 문자열 리터럴 안의 이름, 다른 semantic table 의 동명 컬럼).
     *
     * <p>expression 경로에서 이것은 <b>1차 후보 추림(prefilter)일 뿐 권위 있는 scope 가 아니다.</b>
     * 누락을 막으려 토큰을 넓게 잡으므로 cross-table false positive 가 늘지만, NL2SQL 프롬프트 경로는
     * 이 결과를 {@code ExpressionScopeResolver} (SQL 분석 references 기반, 별칭 해소 포함)로 한 번 더
     * 정밀 scope 해 누출을 제거한다 — {@code ExpressionRetrievalApplier} 참고. resolver 를 태우지 않는
     * read 경로({@code ManifestForSqlService})에서는 본 휴리스틱이 단독 필터로 남는다.
     */
    private static boolean referencesAnyToken(String expr, Set<String> tokens) {
        if (tokens.isEmpty()) return false;
        // hot loop 진입 전 1회 소문자화 — 토큰마다 양쪽 lower 를 반복하지 않도록.
        String exprLower = ExprComments.strip(expr).toLowerCase(Locale.ROOT);
        for (String token : tokens) {
            if (token == null || token.isBlank()) continue;
            if (containsToken(exprLower, token.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** @param lcExpr, lcToken 둘 다 이미 소문자여야 한다 */
    private static boolean containsToken(String lcExpr, String lcToken) {
        int idx = lcExpr.indexOf(lcToken);
        while (idx >= 0) {
            boolean leftOk = idx == 0 || !isIdentifierChar(lcExpr.charAt(idx - 1));
            int end = idx + lcToken.length();
            boolean rightOk = end >= lcExpr.length() || !isIdentifierChar(lcExpr.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            idx = lcExpr.indexOf(lcToken, idx + 1);
        }
        return false;
    }

    private static boolean isIdentifierChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
