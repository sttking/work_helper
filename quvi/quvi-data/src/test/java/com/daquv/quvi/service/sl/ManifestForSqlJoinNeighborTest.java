package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.dto.sl.ManifestForSqlRequest;
import com.daquv.quvi.dto.sl.ManifestForSqlResponse;
import com.daquv.quvi.dto.sl.SemanticScope;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;

/**
 * Purpose: refactor-safety — RELATED scope 의 1-hop 이웃이 <b>어느 edge 에서 나오는가</b>. seed 를
 *          건드리는 edge 를 고르는 1단과 그 본문에서 이웃 이름을 찾는 2단이 같은 식별자 규칙을
 *          써야 한다 — 규칙이 갈리면 "edge 는 들어왔는데 이웃 이름은 안 붙는" 응답이 나온다.
 */
@ExtendWith(MockitoExtension.class)
class ManifestForSqlJoinNeighborTest {

    private static final String USER = "u1";
    private static final long VERSION_ID = 100L;

    @Mock private SettingService settingService;
    @Mock private SlVersionService slVersionService;
    @Mock private SemanticService semanticService;
    @Mock private EvalCaseSqlAnalyzer sqlAnalyzer;
    @Mock private SqlTableResolver sqlTableResolver;

    @InjectMocks private ManifestForSqlService service;

    @BeforeEach
    void resolveUser() {
        Setting setting = mock(Setting.class);
        when(settingService.loadSetting(USER)).thenReturn(setting);
        when(settingService.effectiveUniverseId(setting)).thenReturn(7L);

        LayerVersion version = mock(LayerVersion.class);
        when(version.getVersionId()).thenReturn(VERSION_ID);
        when(slVersionService.findMainVersionForUniverse(7L)).thenReturn(Optional.of(version));
    }

    @Test
    @DisplayName("edge 가 대문자 관례로 쓰였어도 이웃이 붙는다")
    void findsNeighborThroughUppercaseEdge() {
        givenManifest(manifest(List.of(
                edge("INNER JOIN MIS_EMP_INFO ON AICFO_CASH.CASH_AMT = MIS_EMP_INFO.emp_no", "잔액-사원"))));
        givenSeed("aicfo_cash");

        ManifestForSqlResponse res = service.build(USER, req(SemanticScope.RELATED));

        assertThat(modelNames(res)).containsExactlyInAnyOrder("aicfo_cash", "mis_emp_info");
        assertThat(joinExprs(res))
                .containsExactly("INNER JOIN MIS_EMP_INFO ON AICFO_CASH.CASH_AMT = MIS_EMP_INFO.emp_no");
    }

    @Test
    @DisplayName("seed 이름이 부분 문자열로만 등장하는 edge 는 이웃을 만들지 않는다")
    void substringOnlyEdgeYieldsNoNeighbor() {
        givenManifest(manifest(List.of(
                edge("INNER JOIN mis_emp_info ON aicfo_cash_position.pos_amt = mis_emp_info.emp_no",
                        "잔액상세-사원"))));
        givenSeed("aicfo_cash");

        ManifestForSqlResponse res = service.build(USER, req(SemanticScope.RELATED));

        assertThat(modelNames(res)).containsExactly("aicfo_cash");
        assertThat(joinExprs(res)).isEmpty();
    }

    // ===== fixtures =====

    private void givenManifest(Map<String, Object> manifest) {
        when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenReturn(json(manifest));
    }

    private static String json(Map<String, Object> manifest) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(manifest);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private void givenSeed(String... modelNames) {
        when(sqlAnalyzer.analyze(eq(VERSION_ID), eq("sql")))
                .thenReturn(analyzed(modelNames));
        when(sqlTableResolver.resolve(eq(VERSION_ID), anySet()))
                .thenReturn(new SqlTableResolver.Result(new LinkedHashSet<>(List.of(modelNames)), Set.of()));
    }

    private static AnalyzeSqlResult analyzed(String... tables) {
        return AnalysisFixtures.analyzed().tables(tables).build();
    }

    private static ManifestForSqlRequest req(SemanticScope scope) {
        return new ManifestForSqlRequest("sql", scope);
    }

    /** aicfo_cash 의 이름은 aicfo_cash_position 의 부분 문자열이고, 컬럼은 서로 다르다. */
    private static Map<String, Object> manifest(List<Map<String, Object>> edges) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(
                model("aicfo_cash", "aicfo_cash", "cash_amt"),
                model("aicfo_cash_position", "aicfo_cash_position", "pos_amt"),
                model("mis_emp_info", "mis_emp_info", "emp_no")));
        manifest.put("expressions", List.of());
        manifest.put("join_graph", Map.of("edges", edges));
        manifest.put("saved_queries", List.of());
        return manifest;
    }

    private static Map<String, Object> edge(String expr, String description) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("expr", expr);
        e.put("description", description);
        return e;
    }

    private static Map<String, Object> model(String name, String alias, String... columns) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        Map<String, Object> nodeRelation = new LinkedHashMap<>();
        nodeRelation.put("alias", alias);
        m.put("node_relation", nodeRelation);
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String column : columns) {
            Map<String, Object> el = new LinkedHashMap<>();
            el.put("name", column);
            el.put("column", column);
            elements.add(el);
        }
        m.put("columns", elements);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static List<String> modelNames(ManifestForSqlResponse res) {
        List<Map<String, Object>> models =
                (List<Map<String, Object>>) res.getManifest().getOrDefault("semantic_tables", List.of());
        List<String> out = new ArrayList<>();
        for (Map<String, Object> m : models) {
            out.add((String) m.get("name"));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<String> joinExprs(ManifestForSqlResponse res) {
        Object joinGraph = res.getManifest().get("join_graph");
        if (!(joinGraph instanceof Map<?, ?> jg)) {
            return List.of();
        }
        List<Map<String, Object>> edges =
                (List<Map<String, Object>>) ((Map<String, Object>) jg).getOrDefault("edges", List.of());
        List<String> out = new ArrayList<>();
        for (Map<String, Object> e : edges) {
            out.add((String) e.get("expr"));
        }
        return out;
    }
}
