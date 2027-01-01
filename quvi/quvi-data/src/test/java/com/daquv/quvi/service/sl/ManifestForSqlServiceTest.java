package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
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

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.sl.ManifestForSqlRequest;
import com.daquv.quvi.dto.sl.ManifestForSqlResponse;
import com.daquv.quvi.dto.sl.SemanticScope;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: refactor-safety — scope 별 subset 조립 동작(MINIMAL/RELATED/FULL, 1-hop join 이웃 확장,
 *          전역 catalog 요약, parse-failure 처리)을 input(manifest + 참조) → output(response) 수준으로
 *          잠근다. 분석/DB 의존은 모두 mock — 조립 분기 회귀만 신호로 남긴다 (verify(mock).* 미사용).
 *          references contract 자체는 {@code SqlReferencesTest} 가 별도로 잠근다.
 */
@ExtendWith(MockitoExtension.class)
class ManifestForSqlServiceTest {

    private static final String USER = "u1";
    private static final long VERSION_ID = 100L;

    @Mock private SettingService settingService;
    @Mock private SlVersionService slVersionService;
    @Mock private SemanticService semanticService;
    @Mock private EvalCaseSqlAnalyzer sqlAnalyzer;
    @Mock private SqlTableResolver sqlTableResolver;

    @InjectMocks private ManifestForSqlService service;

    @BeforeEach
    void resolveUserAndManifest() {
        Setting setting = mock(Setting.class);
        when(settingService.loadSetting(USER)).thenReturn(setting);
        when(settingService.effectiveUniverseId(setting)).thenReturn(7L);

        LayerVersion version = mock(LayerVersion.class);
        when(version.getVersionId()).thenReturn(VERSION_ID);
        when(slVersionService.findMainVersionForUniverse(7L)).thenReturn(Optional.of(version));

        when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenReturn(json(fullManifest()));
    }

    @Test
    @DisplayName("MINIMAL: 참조 model 만, join 이웃/catalog 요약 없음")
    void minimalReturnsOnlyReferencedTables() {
        // Given — SQL 이 Orders, Customers 참조
        when(sqlAnalyzer.analyze(eq(VERSION_ID), eq("sql"))).thenReturn(analyzeResult(true, "orders", "customers"));
        when(sqlTableResolver.resolve(eq(VERSION_ID), anySet()))
                .thenReturn(new SqlTableResolver.Result(setOf("Orders", "Customers"), Set.of()));

        // When
        ManifestForSqlResponse res = service.build(USER, req("sql", SemanticScope.MINIMAL));

        // Then
        assertThat(res.getScope()).isEqualTo("MINIMAL");
        assertThat(res.getVersionId()).isEqualTo(VERSION_ID);
        assertThat(res.isParsed()).isTrue();
        assertThat(res.getMatchedTables()).containsExactly("Customers", "Orders");
        assertThat(modelNames(res)).containsExactlyInAnyOrder("Orders", "Customers");
        assertThat(modelNames(res)).doesNotContain("Products");
        // Products-only expression 은 제외, Orders expression 만
        assertThat(exprBodies(res)).containsExactly("SUM(Orders.amount)");
        assertThat(res.getCatalogSummary()).isNull();
    }

    @Test
    @DisplayName("RELATED: 참조 model + 1-hop join 이웃(Products) + 전역 catalog 요약")
    void relatedAddsJoinNeighborAndCatalogSummary() {
        // Given
        when(sqlAnalyzer.analyze(eq(VERSION_ID), eq("sql"))).thenReturn(analyzeResult(true, "orders", "customers"));
        when(sqlTableResolver.resolve(eq(VERSION_ID), anySet()))
                .thenReturn(new SqlTableResolver.Result(setOf("Orders", "Customers"), Set.of()));

        // When
        ManifestForSqlResponse res = service.build(USER, req("sql", SemanticScope.RELATED));

        // Then — Customers↔Products join 으로 Products 가 이웃 진입
        assertThat(modelNames(res)).containsExactlyInAnyOrder("Orders", "Customers", "Products");
        assertThat(exprBodies(res)).containsExactlyInAnyOrder("SUM(Orders.amount)", "MAX(Products.prod_id)");
        assertThat(joinExprs(res)).containsExactly("INNER JOIN Products ON Customers.cust_no = Products.cust_no_ref");
        // catalog 요약은 전체 model
        assertThat(res.getCatalogSummary()).hasSize(3);
        assertThat(res.getCatalogSummary())
                .anySatisfy(s -> assertThat(s).containsEntry("name", "Products").containsEntry("tableName", "products"));
        // matchedTables 는 여전히 SQL 이 직접 참조한 것만 (이웃 제외)
        assertThat(res.getMatchedTables()).containsExactly("Customers", "Orders");
    }

    @Test
    @DisplayName("FULL: 전체 semantic layer, catalog 요약 없음")
    void fullReturnsEntireLayer() {
        // Given
        when(sqlAnalyzer.analyze(eq(VERSION_ID), eq("sql"))).thenReturn(analyzeResult(true, "orders"));
        when(sqlTableResolver.resolve(eq(VERSION_ID), anySet()))
                .thenReturn(new SqlTableResolver.Result(setOf("Orders"), Set.of()));

        // When
        ManifestForSqlResponse res = service.build(USER, req("sql", SemanticScope.FULL));

        // Then
        assertThat(modelNames(res)).containsExactlyInAnyOrder("Orders", "Customers", "Products");
        assertThat(res.getCatalogSummary()).isNull();
        // matchedTables 는 참조한 것만
        assertThat(res.getMatchedTables()).containsExactly("Orders");
    }

    @Test
    @DisplayName("scope 미지정이면 MINIMAL")
    void defaultsToMinimal() {
        when(sqlAnalyzer.analyze(eq(VERSION_ID), eq("sql"))).thenReturn(analyzeResult(true, "orders"));
        when(sqlTableResolver.resolve(eq(VERSION_ID), anySet()))
                .thenReturn(new SqlTableResolver.Result(setOf("Orders"), Set.of()));

        ManifestForSqlResponse res = service.build(USER, req("sql", null));

        assertThat(res.getScope()).isEqualTo("MINIMAL");
        assertThat(modelNames(res)).containsExactly("Orders");
    }

    @Test
    @DisplayName("parse 실패: parsed=false, 빈 manifest — 단 RELATED 는 catalog 요약 유지(전체 fallback 아님)")
    void parseFailureYieldsEmptyManifestButKeepsCatalogSummaryForRelated() {
        // Given — 분석이 참조를 못 뽑음
        when(sqlAnalyzer.analyze(eq(VERSION_ID), eq("bad"))).thenReturn(analyzeResult(false));
        when(sqlTableResolver.resolve(eq(VERSION_ID), anySet()))
                .thenReturn(new SqlTableResolver.Result(Set.of(), Set.of()));

        // When
        ManifestForSqlResponse res = service.build(USER, req("bad", SemanticScope.RELATED));

        // Then
        assertThat(res.isParsed()).isFalse();
        assertThat(res.getMatchedTables()).isEmpty();
        assertThat(modelNames(res)).isEmpty();
        assertThat(joinExprs(res)).isEmpty();           // filterJoinsByTables 의 빈-리스트=전체 함정 회피
        assertThat(res.getCatalogSummary()).hasSize(3); // 전체 manifest 로 silent fallback 하지 않음
    }

    @Test
    @DisplayName("unresolved table 은 응답에 보고 (정렬)")
    void reportsUnresolvedTables() {
        when(sqlAnalyzer.analyze(eq(VERSION_ID), eq("sql"))).thenReturn(analyzeResult(true, "orders", "legacy_tmp"));
        when(sqlTableResolver.resolve(eq(VERSION_ID), anySet()))
                .thenReturn(new SqlTableResolver.Result(setOf("Orders"), setOf("legacy_tmp")));

        ManifestForSqlResponse res = service.build(USER, req("sql", SemanticScope.MINIMAL));

        assertThat(res.getUnresolvedTables()).containsExactly("legacy_tmp");
        assertThat(res.getMatchedTables()).containsExactly("Orders");
    }

    // ===== fixtures =====

    private static ManifestForSqlRequest req(String sql, SemanticScope scope) {
        return new ManifestForSqlRequest(sql, scope);
    }

    private static Set<String> setOf(String... values) {
        return new LinkedHashSet<>(List.of(values));
    }

    /** Orders / Customers / Products + Customers↔Products join + model 별 고유 expression. */
    private static Map<String, Object> fullManifest() {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(
                model("Orders", "orders", "주문", List.of(element("amount", "NUMBER", "금액", "amount"))),
                model("Customers", "customers", "고객", List.of(element("cust_no", "STRING", "고객번호", "cust_no"))),
                model("Products", "products", "상품", List.of(
                        element("prod_id", "STRING", "상품ID", "prod_id"),
                        element("cust_no_ref", "STRING", "고객참조", "cust_no_ref")))));
        manifest.put("expressions", List.of(
                Map.of("expr", "SUM(Orders.amount)", "description", "주문 합계"),
                Map.of("expr", "MAX(Products.prod_id)", "description", "최대 상품ID")));
        manifest.put("join_graph", Map.of("edges", List.of(
                Map.of("expr", "INNER JOIN Products ON Customers.cust_no = Products.cust_no_ref",
                        "description", "고객-상품 조인"))));
        manifest.put("saved_queries", List.of());
        return manifest;
    }

    private static Map<String, Object> model(String name, String alias, String description,
                                             List<Map<String, Object>> elements) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", description);
        Map<String, Object> nodeRelation = new LinkedHashMap<>();
        nodeRelation.put("alias", alias);
        nodeRelation.put("schema_name", "public");
        nodeRelation.put("database", null);
        m.put("node_relation", nodeRelation);
        m.put("columns", elements);
        return m;
    }

    private static Map<String, Object> element(String name, String type, String description, String column) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("type", type);
        e.put("description", description);
        e.put("column", column);
        return e;
    }

    private static String json(Map<String, Object> manifest) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(manifest);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static AnalyzeSqlResult analyzeResult(boolean valid, String... tables) {
        return valid
                ? AnalysisFixtures.analyzed().tables(tables).build()
                : AnalysisFixtures.unreadable("parse failed");
    }

    // ===== response readers =====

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
    private static List<String> exprBodies(ManifestForSqlResponse res) {
        List<Map<String, Object>> exprs =
                (List<Map<String, Object>>) res.getManifest().getOrDefault("expressions", List.of());
        List<String> out = new ArrayList<>();
        for (Map<String, Object> e : exprs) {
            out.add((String) e.get("expr"));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<String> joinExprs(ManifestForSqlResponse res) {
        Map<String, Object> joinGraph = (Map<String, Object>) res.getManifest().get("join_graph");
        if (joinGraph == null) {
            return List.of();
        }
        List<Map<String, Object>> edges = (List<Map<String, Object>>) joinGraph.getOrDefault("edges", List.of());
        List<String> out = new ArrayList<>();
        for (Map<String, Object> e : edges) {
            out.add((String) e.get("expr"));
        }
        return out;
    }
}
