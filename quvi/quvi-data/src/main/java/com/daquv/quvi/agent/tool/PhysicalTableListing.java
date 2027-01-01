package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.controller.InformationSchemaController;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.dto.introspection.DbSchemaListDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseService;

/**
 * 이 Universe 의 DB Source 하나가 보이는 Physical Table — ImportTables 가 source db 에 표를 받지 않았을 때 읽는 것으로, Import
 * Tables from DB 의 목록 단계와 같은 읽기다. 이미 Semantic Table 이 가리키는 것(linked)과, Semantic Table 이 가리키는데 이 목록에 없는
 * 것(Drift), 다른 자리의 Semantic Table 이 이름을 이미 써서 들일 수 없는 것을 함께 표시한다. 아무것도 쓰지 않는다.
 */
final class PhysicalTableListing {

    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 500;

    private final InformationSchemaController introspection;
    private final SemanticLayerController semanticLayer;
    private final UniverseService universes;
    private final DbSourceService dbSources;

    PhysicalTableListing(InformationSchemaController introspection, SemanticLayerController semanticLayer,
                         UniverseService universes, DbSourceService dbSources) {
        this.introspection = introspection;
        this.semanticLayer = semanticLayer;
        this.universes = universes;
        this.dbSources = dbSources;
    }

    String list(ToolState state, Long universeId, SemanticLayerOps.SourcePick source, String schemaArg,
                String queryArg, Integer limitArg) {
        Long dbSourceId = source.dbSourceId();
        String requested = SemanticLayerOps.text(schemaArg);
        String defaultSchema = SemanticLayerOps.dataOf(introspection.getDefaultSchema(dbSourceId));
        String schema = requested != null ? requested : defaultSchema;
        List<DbTableMetadataDto> tables = SemanticLayerOps.dataOf(introspection.getTables(dbSourceId, schema));
        tables = tables == null ? List.of() : tables;

        // linked 는 (소스, schema, catalog, table) 이 같은 Semantic Table 이다 — 다른 schema 의 같은 이름은 linked 가 아니다.
        // 목록은 연결의 catalog 만 읽으므로, 다른 catalog 를 적은 Semantic Table 은 linked 도 Drift 후보도 아니다.
        Long binding = universes.universeSourceIdFor(universeId, dbSourceId);
        String readCatalog = dbSources.findById(dbSourceId).map(DbSource::readCatalog).orElse(null);
        List<SemanticTable> ours = new ArrayList<>();
        List<SemanticTable> all = SemanticLayerOps.dataOf(semanticLayer.getSemanticTables(state.getVersionId()));
        for (SemanticTable t : all == null ? List.<SemanticTable>of() : all) {
            if (Objects.equals(t.getUniverseSourceId(), binding) && sameSchema(t.getSchemaName(), schema, defaultSchema)
                    && DbSource.catalogCovered(t.getDbName(), readCatalog)) {
                ours.add(t);
            }
        }
        Map<String, SemanticTable> linkedByName = new LinkedHashMap<>();
        // 새 Semantic Table 의 이름은 Physical Table 이름이고 Version 안에서 하나다 — 어느 소스·schema 의 것이든 이름을 막는다.
        Map<String, SemanticTable> holderByName = new HashMap<>();
        if (all != null) all.forEach(t -> holderByName.putIfAbsent(fold(t.getName()), t));
        ours.forEach(t -> linkedByName.putIfAbsent(fold(t.getTableName()), t));

        String query = queryArg == null ? "" : queryArg.strip().toLowerCase(Locale.ROOT);
        int limit = limitArg == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, limitArg));
        List<Map<String, Object>> rows = new ArrayList<>();
        int matched = 0;
        Set<String> seen = new HashSet<>();
        for (DbTableMetadataDto t : tables) {
            seen.add(fold(t.getTableName()));
            if (!query.isEmpty() && !contains(t.getTableName(), query) && !contains(t.getComment(), query)) {
                continue;
            }
            matched++;
            if (rows.size() >= limit) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tableName", t.getTableName());
            if (t.getObjectType() != null) row.put("objectType", t.getObjectType());
            if (t.getComment() != null && !t.getComment().isBlank()) row.put("comment", t.getComment());
            if (t.getRowCount() != null) row.put("rowCount", t.getRowCount());
            SemanticTable linked = linkedByName.get(fold(t.getTableName()));
            SemanticTable holder = holderByName.get(fold(t.getTableName()));
            if (linked != null) {
                row.put("semanticTable", linked.getName());
            } else if (holder != null) {
                row.put("nameTakenBy", holder.getName());
            }
            rows.add(row);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("dbSourceId", dbSourceId);
        data.put("dbSource", source.label());
        data.put("schema", schema);
        data.put("total", matched);
        data.put("shown", rows.size());
        data.put("tables", rows);
        if (rows.size() < matched) {
            data.put("note", (matched - rows.size()) + " more not shown — narrow with query or raise limit.");
        }
        // 빈 목록은 Drift 를 셈하지 않는다 — 권한이 없거나 읽기가 실패한 것을 "다 지워졌다" 로 읽게 된다.
        if (!tables.isEmpty()) {
            List<String> missing = ours.stream().filter(t -> !seen.contains(fold(t.getTableName())))
                    .map(SemanticTable::getName).toList();
            if (!missing.isEmpty()) data.put("notInDb", missing);
        }
        if (requested == null) {
            DbSchemaListDto schemas = SemanticLayerOps.dataOf(introspection.getSchemas(dbSourceId));
            boolean listable = schemas != null && schemas.isListable();
            // 게이트웨이처럼 schema 를 나열하지 못하는 DB Source 는 schema 를 이름으로 준다 — 빈 목록과 구별한다.
            data.put("schemasListable", listable);
            if (listable) {
                data.put("schemas", schemas.getSchemas().stream().map(DbSchemaSummaryDto::getSchemaName).toList());
                // 개수는 DB 가 schema 마다 묻지 않고는 세지 못하면 비어 있다 — 그 schema 는 이 map 에 없다.
                Map<String, Integer> counts = new LinkedHashMap<>();
                schemas.getSchemas().stream().filter(s -> s.getTableCount() != null)
                        .forEach(s -> counts.put(s.getSchemaName(), s.getTableCount()));
                data.put("schemaTableCounts", counts);
            }
        }
        return ToolResponse.success(data);
    }

    // Semantic Table 의 schema 가 비었으면 그 소스의 기본 schema 다. 기본 schema 를 모르면 이름을 준 schema 와 다른 것으로 본다.
    private static boolean sameSchema(String semanticSchema, String readSchema, String defaultSchema) {
        String place = semanticSchema == null || semanticSchema.isBlank() ? defaultSchema : semanticSchema;
        return readSchema == null || readSchema.equalsIgnoreCase(place);
    }

    private static String fold(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    private static boolean contains(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }
}
