package com.daquv.quvi.service.mcp.server;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.JsonMappers;

/**
 * 화면 도구의 테이블 풀이({@link McpScreenTables})를 실제 {@link SqlSourceRouter}·{@link SqlTableResolver} 로 세운다 — Semantic
 * Layer 는 Universe 마다 main 하나, 그 안의 Semantic Table 과 컬럼(Semantic 이름 → DB 이름)만 테스트가 준다.
 */
final class ScreenTablesFixture {

    /** @param columns Semantic Layer 컬럼 이름 → DB 의 컬럼 이름 */
    record Table(String name, Long universeSourceId, String schema, String physical, Map<String, String> columns) {
    }

    private final Map<String, Long> universeOfUser = new LinkedHashMap<>();
    private final Map<Long, List<Table>> tablesOfUniverse = new LinkedHashMap<>();

    ScreenTablesFixture person(String userId, Long universeId) {
        universeOfUser.put(userId, universeId);
        return this;
    }

    ScreenTablesFixture table(Long universeId, Table table) {
        tablesOfUniverse.computeIfAbsent(universeId, k -> new ArrayList<>()).add(table);
        return this;
    }

    /** universe 의 main version id 는 universe id 에 1000 을 더한 값이다. */
    McpScreenTables build() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenAnswer(i -> universeOfUser.get(i.<String>getArgument(0)));
        SlVersionService versions = mock(SlVersionService.class);
        when(versions.findMainVersionForUniverse(any())).thenAnswer(i -> {
            Long universeId = i.getArgument(0);
            if (!tablesOfUniverse.containsKey(universeId)) {
                return Optional.empty();
            }
            LayerVersion main = mock(LayerVersion.class);
            when(main.getVersionId()).thenReturn(universeId + 1000);
            return Optional.of(main);
        });
        SemanticTableRepository repository = mock(SemanticTableRepository.class);
        when(repository.findByVersionIdOrderByNameAsc(anyLong())).thenAnswer(i -> entities(i.<Long>getArgument(0) - 1000));
        LayerVersionRepository layerVersions = mock(LayerVersionRepository.class);
        when(layerVersions.findById(anyLong())).thenReturn(Optional.empty());
        SqlTableResolver resolver = new SqlTableResolver(repository, layerVersions, mock(ActiveMainManifestCache.class));
        SemanticService semantic = mock(SemanticService.class);
        when(semantic.findSemanticLayerJsonByVersionId(anyLong())).thenAnswer(i -> manifest(i.<Long>getArgument(0) - 1000));
        return new McpScreenTables(settings, versions, new SqlSourceRouter(resolver), resolver, semantic);
    }

    private List<SemanticTable> entities(Long universeId) {
        return tablesOfUniverse.getOrDefault(universeId, List.of()).stream()
                .map(t -> SemanticTable.builder().versionId(universeId + 1000).universeSourceId(t.universeSourceId())
                        .name(t.name()).schemaName(t.schema()).tableName(t.physical()).build())
                .toList();
    }

    private String manifest(Long universeId) {
        List<Map<String, Object>> semanticTables = new ArrayList<>();
        for (Table t : tablesOfUniverse.getOrDefault(universeId, List.of())) {
            Map<String, Object> relation = new LinkedHashMap<>();
            relation.put("alias", t.physical());
            relation.put("schema_name", t.schema());
            List<Map<String, Object>> columns = new ArrayList<>();
            t.columns().forEach((name, physical) -> columns.add(Map.of("name", name, "column", physical)));
            semanticTables.add(Map.of("name", t.name(), "universe_source_id", t.universeSourceId(),
                    "node_relation", relation, "columns", columns));
        }
        try {
            return JsonMappers.DEFAULT.writeValueAsString(Map.of("semantic_tables", semanticTables));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
