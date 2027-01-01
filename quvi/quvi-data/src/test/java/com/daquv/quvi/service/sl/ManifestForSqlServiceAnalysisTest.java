package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.universe.UniverseService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.sl.ManifestForSqlRequest;
import com.daquv.quvi.dto.sl.ManifestForSqlResponse;
import com.daquv.quvi.dto.sl.SemanticScope;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * Purpose: refactor-safety — {@code /semantic-layer/manifest-for-sql} 의 핵심 이음매
 * (SQL → 분석기 references → {@code SqlTableResolver} → subset)가 <b>실물 파싱 위에서</b>
 * 합쳐지는지. FROM/JOIN 이 {@code references.tables} 로 나온다는 전제가 여기 걸려 있다.
 */
class ManifestForSqlServiceAnalysisTest {

    private static final String USER = "u1";
    private static final long VERSION_ID = 1L;

    private ManifestForSqlService service;

    /** manifest 없이 원문만 읽는 분석기 — 카탈로그 대조 경로가 쓰는 것과 같은 설정이다. */
    private static SqlAnalysisService analyzer() {
        return new SqlAnalysisService(null, "postgres");
    }

    @BeforeEach
    void setUp() {
        SqlAnalysisService analysisClient = analyzer();
        EvalCaseSqlAnalyzer realEngineAnalyzer = new EvalCaseSqlAnalyzer(null, null, null) {
            @Override
            public AnalyzeSqlResult analyze(Long versionId, String sql) {
                return analysisClient.analyze(sql, false);
            }

            @Override
            public AnalyzeSqlResult analyze(Long versionId, String sql, String dialectOverride) {
                return analysisClient.analyze(sql, false);
            }
        };

        // 실제 resolver + 시드된 model repo (Orders/Customers/Products, name != tableName 으로 wrapping).
        // model() 은 when() 바깥에서 먼저 생성 — when().thenReturn() 인자 평가 중 lenient().when() 이
        // 중첩되면 Mockito UnfinishedStubbing 으로 깨진다.
        SemanticTable orders = model("Orders", "orders");
        SemanticTable customers = model("Customers", "customers");
        SemanticTable products = model("Products", "products");
        SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(orders, customers, products));
        SqlTableResolver resolver = new SqlTableResolver(tableRepository, mock(LayerVersionRepository.class), new ActiveMainManifestCache());

        SemanticService semanticService = mock(SemanticService.class);
        when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenReturn(manifestJson());

        SettingService settingService = mock(SettingService.class);
        DbSource db = mock(DbSource.class);
        lenient().when(db.getId()).thenReturn(1L);
        Setting setting = mock(Setting.class);
        when(setting.getUniverseId()).thenReturn(7L);
        when(settingService.loadSetting(USER)).thenReturn(setting);

        SlVersionService versionService = mock(SlVersionService.class);
        LayerVersion version = mock(LayerVersion.class);
        lenient().when(version.getVersionId()).thenReturn(VERSION_ID);
        when(versionService.findMainVersionForUniverse(any())).thenReturn(Optional.of(version));

        service = new ManifestForSqlService(settingService, versionService, semanticService,
                realEngineAnalyzer, resolver);
    }

    @Test
    @DisplayName("MINIMAL: JOIN SQL → 실제 분석 참조(orders, customers)가 model 로 매핑되어 그 둘만 남는다")
    void minimalKeepsOnlyJoinedTables() {
        String sql = "SELECT o.id, c.cust_no FROM orders o "
                + "INNER JOIN customers c ON c.id = o.customer_id";

        ManifestForSqlResponse res = service.build(USER, new ManifestForSqlRequest(sql, SemanticScope.MINIMAL));

        assertThat(res.isParsed()).isTrue();
        assertThat(res.getMatchedTables()).containsExactly("Customers", "Orders");
        assertThat(modelNames(res)).containsExactlyInAnyOrder("Orders", "Customers");
        assertThat(modelNames(res)).doesNotContain("Products");
        assertThat(res.getCatalogSummary()).isNull();
    }

    // ===== fixtures =====

    private static SemanticTable model(String name, String tableName) {
        SemanticTable m = mock(SemanticTable.class);
        lenient().when(m.getName()).thenReturn(name);
        lenient().when(m.getTableName()).thenReturn(tableName);
        return m;
    }

    private static String manifestJson() {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(manifest());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> manifest() {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(
                tableNode("Orders", "orders"),
                tableNode("Customers", "customers"),
                tableNode("Products", "products")));
        manifest.put("expressions", List.of());
        manifest.put("join_graph", Map.of("edges", List.of()));
        manifest.put("saved_queries", List.of());
        return manifest;
    }

    private static Map<String, Object> tableNode(String name, String alias) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", name);
        Map<String, Object> nodeRelation = new LinkedHashMap<>();
        nodeRelation.put("alias", alias);
        m.put("node_relation", nodeRelation);
        m.put("columns", List.of());
        return m;
    }

    @SuppressWarnings("unchecked")
    private static List<String> modelNames(ManifestForSqlResponse res) {
        List<Map<String, Object>> models =
                (List<Map<String, Object>>) res.getManifest().getOrDefault("semantic_tables", List.of());
        return models.stream().map(m -> (String) m.get("name")).toList();
    }
}
