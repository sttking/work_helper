package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprReferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.sl.ManifestForSqlRequest;
import com.daquv.quvi.dto.sl.ManifestForSqlResponse;
import com.daquv.quvi.dto.sl.SemanticScope;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 주어진 SQL 과 관련된 semantic layer subset 을 만든다 — SQL 이 참조하는 table/column 에 대응하는
 * semantic table/expression/join 만 추려 반환한다 (SQL 참조 추출 모듈 재사용).
 *
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ManifestForSqlService {

    private final SettingService settingService;
    private final SlVersionService slVersionService;
    private final SemanticService semanticService;
    // 이름과 달리 EvalCase 전용이 아니다 — ExpressionEvalCaseLabelLoader 처럼 비-agent 경로가 공용으로 쓴다.
    private final EvalCaseSqlAnalyzer sqlAnalyzer;
    private final SqlTableResolver sqlTableResolver;

    public ManifestForSqlResponse build(String userId, ManifestForSqlRequest request) {
        SemanticScope scope = request.getScope() != null ? request.getScope() : SemanticScope.MINIMAL;

        Long versionId = resolveMainVersionId(userId);

        // rewrite=false: 참조만 필요하다. resolver 가 name·tableName 양쪽을 매칭하므로 입력 SQL 이
        // wrapping 이름이든 물리 이름이든 그대로 semantic table 로 떨어진다.
        AnalyzeSqlResult result = sqlAnalyzer.analyze(versionId, request.getSql());
        ExprReferences refs = ExprReferences.from(result);
        boolean parsed = isParsed(result, refs);

        // SlVersionSerializer 를 직접 부르면 main commit 의 manifest 캐시를 우회해 요청마다 카탈로그 전량을 DB 에서 다시 읽는다.
        Map<String, Object> fullManifest = new SemanticLayerLoader(userId, semanticService, versionId).loadSemanticLayer();
        SqlTableResolver.Result resolved = sqlTableResolver.resolve(versionId, refs.tables());

        Set<String> selected = selectTables(scope, resolved.semanticTableNames(), fullManifest);

        Map<String, Object> manifest = (scope == SemanticScope.FULL)
                ? fullManifest
                : subset(fullManifest, new ArrayList<>(selected));

        List<Map<String, Object>> catalogSummary =
                (scope == SemanticScope.RELATED) ? catalogSummary(fullManifest) : null;

        return ManifestForSqlResponse.builder()
                .scope(scope.name())
                .versionId(versionId)
                .parsed(parsed)
                .matchedTables(sorted(resolved.semanticTableNames()))
                .unresolvedTables(sorted(resolved.unresolvedTables()))
                .manifest(manifest)
                .catalogSummary(catalogSummary)
                .build();
    }

    // ===== resolution =====

    private Long resolveMainVersionId(String userId) {
        Setting setting = settingService.loadSetting(userId);
        Long universeId = settingService.effectiveUniverseId(setting);
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "현재 사용자에 설정된 Universe 가 없습니다. 관리자에서 Universe 를 설정하세요.");
        }
        return slVersionService.findMainVersionForUniverse(universeId)
                .map(LayerVersion::getVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "활성 Semantic Layer Version 이 없습니다. (universeId=" + universeId + ")"));
    }

    private boolean isParsed(AnalyzeSqlResult result, ExprReferences refs) {
        return result != null && result.isValid();
    }

    // ===== scope selection =====

    private Set<String> selectTables(SemanticScope scope, Set<String> seed, Map<String, Object> fullManifest) {
        if (scope == SemanticScope.FULL) {
            return new LinkedHashSet<>(SemanticSchemaBuilder.listAllTableNames(fullManifest));
        }
        Set<String> selected = new LinkedHashSet<>(seed);
        if (scope == SemanticScope.RELATED) {
            selected.addAll(joinNeighbors(fullManifest, seed));
        }
        return selected;
    }

    /**
     * seed semantic table 과 join 으로 직접 연결된 1-hop 이웃 semantic table. seed 를 건드리는 join edge 를 모은 뒤
     * 그 expr 본문에 등장하는 다른 semantic table token(name / 물리 tableName)을 이웃으로 수집한다.
     */
    @SuppressWarnings("unchecked")
    private Set<String> joinNeighbors(Map<String, Object> fullManifest, Set<String> seed) {
        if (seed.isEmpty()) {
            return Set.of();
        }
        List<Map<String, Object>> seedJoins =
                SemanticSchemaBuilder.filterJoinsByTables(fullManifest, new ArrayList<>(seed));
        if (seedJoins.isEmpty()) {
            return Set.of();
        }
        List<Map<String, Object>> allTables = (List<Map<String, Object>>) fullManifest.getOrDefault(
                "semantic_tables", List.of());

        Set<String> neighbors = new LinkedHashSet<>();
        for (Map<String, Object> join : seedJoins) {
            Object exprObj = join.get("expr");
            if (!(exprObj instanceof String expr)) {
                continue;
            }
            for (Map<String, Object> table : allTables) {
                String name = (String) table.get("name");
                if (name == null || seed.contains(name)) {
                    continue;
                }
                String alias = alias(table);
                if (tokenPresent(expr, name) || (alias != null && tokenPresent(expr, alias))) {
                    neighbors.add(name);
                }
            }
        }
        return neighbors;
    }

    // ===== subset assembly =====

    /**
     * full manifest 와 동일 shape 의 subset 을 만든다. semantic_tables 는 선택 semantic table 로 직접 필터링하고
     * (node_relation·semantic columns·rls 등 full object 보존), expressions/join_graph.edges 는
     * {@link SemanticSchemaBuilder} 의 scope 필터를 재사용한다 — 직렬화된 expression/edge 가 이미
     * {@code {expr, description}} 라 build/filter 출력과 동일 shape 이므로 손실 없다.
     *
     * <p>expression scope 는 recall-우선 prefilter(name/물리명/tableName substring)다 — 별칭 해소까지
     * 반영하는 {@code ExpressionScopeResolver} 를 <b>여기서는 태우지 않는다</b>(NL2SQL 프롬프트·quvibot
     * 경로는 탄다). 이 표면은 SQL 수정 컨텍스트라 over-inclusion 이 허용되기 때문이다.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> subset(Map<String, Object> fullManifest, List<String> semanticTableNames) {
        Set<String> nameSet = new LinkedHashSet<>(semanticTableNames);

        List<Map<String, Object>> allTables = (List<Map<String, Object>>) fullManifest.getOrDefault(
                "semantic_tables", List.of());
        List<Map<String, Object>> tables = new ArrayList<>();
        for (Map<String, Object> table : allTables) {
            if (nameSet.contains((String) table.get("name"))) {
                tables.add(table);
            }
        }

        // build() 는 묶음 축 응답이라 평평한 expression 리스트가 없다 — 같은 필터를 노출하는
        // filterExpressionsByTables 를 직접 부른다(분석기로 가는 manifest 는 묶음 축이 아니다).
        Object expressions = SemanticSchemaBuilder.filterExpressionsByTables(fullManifest, semanticTableNames);

        // filterJoinsByTables 는 빈 리스트면 전체 edge 를 돌려준다(noFilter) — 선택 semantic table 이 없으면 직접 빈 edges.
        List<Map<String, Object>> edges = semanticTableNames.isEmpty()
                ? List.of()
                : SemanticSchemaBuilder.filterJoinsByTables(fullManifest, semanticTableNames);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("semantic_tables", tables);
        out.put("expressions", expressions);
        out.put("join_graph", Map.of("edges", edges));
        out.put("saved_queries", List.of());
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> catalogSummary(Map<String, Object> fullManifest) {
        List<Map<String, Object>> allTables = (List<Map<String, Object>>) fullManifest.getOrDefault(
                "semantic_tables", List.of());
        List<Map<String, Object>> out = new ArrayList<>(allTables.size());
        for (Map<String, Object> table : allTables) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", table.get("name"));
            entry.put("tableName", alias(table));
            entry.put("description", table.get("description"));
            out.add(entry);
        }
        return out;
    }

    // ===== helpers =====

    @SuppressWarnings("unchecked")
    private static String alias(Map<String, Object> table) {
        Object nodeRelation = table.get("node_relation");
        if (nodeRelation instanceof Map<?, ?> nr) {
            Object alias = ((Map<String, Object>) nr).get("alias");
            if (alias instanceof String s && !s.isBlank()) {
                return s;
            }
        }
        return null;
    }

    /**
     * 이웃 판정도 edge 를 고른 필터와 같은 matcher 를 써야 한다 — 규칙이 갈리면 "edge 는 들어왔는데
     * 이웃 이름은 안 붙는" 응답이 나온다.
     */
    private static boolean tokenPresent(String expr, String token) {
        return SemanticSchemaBuilder.tokenPresent(expr, token);
    }

    private static List<String> sorted(Set<String> values) {
        List<String> out = new ArrayList<>(values);
        Collections.sort(out);
        return out;
    }
}
