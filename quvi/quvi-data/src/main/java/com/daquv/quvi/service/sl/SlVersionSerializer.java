package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.manifest.ManifestColumns;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sql.ConnectionPoolCache;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SlVersionSerializer {

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticAccessRuleRepository accessRuleRepository;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final DbSourceRepository dbConnectionRepository;
    private final UniverseSourceRepository universeSourceRepository;
    private final InformationSchemaService informationSchemaService;
    private final LayerVersionRepository layerVersionRepository;

    /** 이 Map 의 shape 는 manifest 소비자(SL 치환·권한 셰이핑)가 정한다 — 키를 바꾸면 함께 가야 한다. */
    public Map<String, Object> serialize(Long versionId) {
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<SemanticExpression> expressions = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(versionId);

        // Batch load all semantic columns to avoid N+1
        List<Long> tableIds = tables.stream().map(SemanticTable::getTableId).toList();
        List<SemanticColumn> allColumns = tableIds.isEmpty()
                ? List.of() : TableScopedQueries.columns(columnRepository, versionId, tableIds);
        columnDescriptionHelper.populate(allColumns);
        Map<Long, List<SemanticColumn>> columnsByTable = allColumns.stream()
                .collect(Collectors.groupingBy(SemanticColumn::getTableId));

        // Access Rule batch load (semantic table 당 N행) — N+1 회피. 삽입 순(rls_id) 정렬 유지.
        List<SemanticAccessRule> allAccess = tableIds.isEmpty()
                ? List.of()
                : TableScopedQueries.accessRules(accessRuleRepository, versionId, tableIds);
        Map<Long, List<SemanticAccessRule>> accessRulesByTable = allAccess.stream()
                .collect(Collectors.groupingBy(SemanticAccessRule::getTableId));

        // 기본값은 version 이 아니라 semantic table 이 가리키는 소스에서 온다 — 한 version 안의 semantic table 이라도 소스가
        // 다르면 기본 schema/catalog 가 다르다. 같은 DbSource 는 한 번만 조회한다.
        Map<Long, SourceDefaults> defaultsBySource = resolveSourceDefaults(tables);

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", serializeTables(tables, columnsByTable, accessRulesByTable, defaultsBySource));
        manifest.put("expressions", serializeExpressions(expressions));
        manifest.put("join_graph", serializeJoinGraph(joins));
        manifest.put("saved_queries", List.of());
        Integer universeSourceCount = universeSourceCount(versionId);
        if (universeSourceCount != null) {
            manifest.put(SemanticNames.UNIVERSE_SOURCE_COUNT, universeSourceCount);
        }
        return manifest;
    }

    // 요청자에게 걷힌 manifest 에서는 Universe 가 묶은 소스 수를 다시 셀 수 없다(걷힌 semantic table 의 소스가 빠진다) —
    // 걷히기 전에 싣는다. 묶은 소스는 조립 뒤 바뀌지 않아 manifest 캐시의 지문에 넣지 않는다.
    private Integer universeSourceCount(Long versionId) {
        return layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId)
                .map(universeId -> universeSourceRepository
                        .findByUniverseIdAndSourceKindOrderByUniverseSourceIdAsc(universeId, UniverseSourceKind.DB)
                        .size())
                .orElse(null);
    }

    /**
     * 소스별로 갈리는 값들. {@code schema}/{@code catalog} 는 semantic table 이 비워 뒀을 때의 fallback 이고,
     * {@code dialect} 는 fallback 이 아니라 <b>그 소스의 값 자체</b>다 — semantic table 이 덮을 수 없다.
     */
    private record SourceDefaults(String schema, String catalog, String dialect) {}

    private static final SourceDefaults NO_DEFAULTS = new SourceDefaults(null, null, null);

    /**
     * catalog 자리의 규칙: PROXY+3part(BigQuery/Snowflake/Databricks) gateway DbSource 에 한해
     * databaseName 을 catalog 로 유도하고, 그 값이 유효 catalog 식별자가 아니면(예: "Custom API"
     * 같은 표시 label) 무시한다. 그 외 DbSource(JDBC/BigQuery-SDK/PostgreSQL 등)은 항상 null →
     * catalog 미한정(2-part, 안전 기본).
     * <p>게이트 규칙은 {@link DbSource#resolveCatalogQualifier()} 로 중앙화 — import 다이얼로그의
     * Database 칸 prefill({@code InformationSchemaService.getDefaultCatalog})과 동일 규칙을 공유한다.
     */
    private Map<Long, SourceDefaults> resolveSourceDefaults(List<SemanticTable> tables) {
        Map<Long, SourceDefaults> bySource = new HashMap<>();
        for (SemanticTable table : tables) {
            Long universeSourceId = table.getUniverseSourceId();
            if (universeSourceId == null || bySource.containsKey(universeSourceId)) continue;
            DbSource conn = universeSourceRepository.findById(universeSourceId)
                    .map(UniverseSource::getSourceId)
                    .flatMap(dbConnectionRepository::findById)
                    .orElse(null);
            bySource.put(universeSourceId, conn == null ? NO_DEFAULTS : new SourceDefaults(
                    informationSchemaService.resolveSchema(null, conn),
                    conn.resolveCatalogQualifier(),
                    conn.getDbType() == null ? null : conn.getDbType().toPromptLabel()));
        }
        return bySource;
    }


    /**
     * 그 version 의 manifest 가 싣는 소스 기본값(dialect·schema·catalog)의 출처 — semantic table 이 사는 DbSource 들의 접속 정보
     * 지문. 실행 경로와 같은 지문({@link ConnectionPoolCache#fingerprintOf})이라, 연결 수정을 받지 못한 instance 도 실행
     * 경로를 다시 만드는 바로 그 질문에서 manifest 도 다시 만든다.
     */
    public String sourceFingerprint(Long versionId) {
        TreeSet<Long> universeSourceIds = new TreeSet<>(tableRepository.findDistinctUniverseSourceIdsByVersionId(versionId));
        if (universeSourceIds.isEmpty()) {
            return "";
        }
        // manifest 캐시 hit 마다 도는 경로다 — 소스마다 findById 두 번이 아니라 소스 수와 무관하게 조회 두 번으로 읽는다.
        Map<Long, Long> sourceIdByUniverseSource = new HashMap<>();
        for (UniverseSource binding : universeSourceRepository.findAllById(universeSourceIds)) {
            if (binding.getSourceId() != null) {
                sourceIdByUniverseSource.put(binding.getUniverseSourceId(), binding.getSourceId());
            }
        }
        Map<Long, DbSource> connectionById = new HashMap<>();
        if (!sourceIdByUniverseSource.isEmpty()) {
            for (DbSource conn : dbConnectionRepository.findAllById(new TreeSet<>(sourceIdByUniverseSource.values()))) {
                connectionById.put(conn.getId(), conn);
            }
        }
        StringBuilder joined = new StringBuilder();
        for (Long universeSourceId : universeSourceIds) {
            DbSource conn = connectionById.get(sourceIdByUniverseSource.get(universeSourceId));
            String fingerprint = conn == null ? "-" : ConnectionPoolCache.fingerprintOf(conn);
            joined.append(universeSourceId).append('=').append(fingerprint).append(';');
        }
        return joined.toString();
    }

    public String serializeToJson(Long versionId) {
        Map<String, Object> manifest = serialize(versionId);
        try {
            return JsonMappers.DEFAULT.writeValueAsString(manifest);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "Failed to serialize semantic layer to JSON:" + e.getMessage());
        }
    }

    // ===== Private serialization methods =====

    private List<Map<String, Object>> serializeTables(List<SemanticTable> tables,
                                                       Map<Long, List<SemanticColumn>> columnsByTable,
                                                       Map<Long, List<SemanticAccessRule>> accessRulesByTable,
                                                       Map<Long, SourceDefaults> defaultsBySource) {
        return tables.stream()
                .map(m -> serializeTable(m, columnsByTable.getOrDefault(m.getTableId(), List.of()),
                        accessRulesByTable.getOrDefault(m.getTableId(), List.of()),
                        defaultsBySource.getOrDefault(m.getUniverseSourceId(), NO_DEFAULTS)))
                .filter(Objects::nonNull)
                .toList();
    }

    private Map<String, Object> serializeTable(SemanticTable table, List<SemanticColumn> columns,
                                               List<SemanticAccessRule> accessRules, SourceDefaults sourceDefaults) {
        String identity = SemanticIdentityHelper.forTable(table);
        if (identity == null) {
            log.warn("[serializeTable] skip — semantic table has neither name nor tableName, tableId={}", table.getTableId());
            return null;
        }

        // EXCLUDED / DEPRECATED 는 semantic schema 가 아니다 — 아래 inactive 칸에만 실린다.
        List<SemanticColumn> activeColumns = columns.stream()
                .filter(e -> !e.getVisibility().isInactive())
                .toList();
        List<SemanticColumn> inactiveColumns = columns.stream()
                .filter(e -> e.getVisibility().isInactive())
                .toList();

        log.debug("[serializeTable] table='{}' (id={}), received={}, active={}",
                identity, table.getTableId(), columns.size(), activeColumns.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", identity);
        result.put("description", table.getDescription());
        // 이 semantic table 이 사는 소스의 dialect. 한 version 안에서도 semantic table 마다 다를 수 있으므로 semantic table 에
        // 실린다 — agent 는 소스를 안 보고 이 값만 본다.
        result.put("dialect", sourceDefaults.dialect());
        // 묶음 유도 키. manifest 는 내부 표현이라 좌표를 들어도 되고(node_relation 이 이미 물리명을 든다),
        // agent 표면에서 가리는 일은 SemanticSchemaBuilder 가 한다 — 그쪽은 이 값으로 묶기만 하고 싣지 않는다.
        result.put("universe_source_id", table.getUniverseSourceId());
        result.put("primary_entity", null);
        result.put("config", Map.of("meta", Map.of()));

        // node_relation
        // schemaName override > 그 semantic table 이 가리키는 소스의 기본 schema (런타임 해석)
        String resolvedSchema = (table.getSchemaName() != null && !table.getSchemaName().isBlank())
                ? table.getSchemaName()
                : sourceDefaults.schema();
        // database(catalog) override > PROXY+3part DbSource 의 databaseName fallback (런타임 해석)
        String resolvedDatabase = (table.getDbName() != null && !table.getDbName().isBlank())
                ? table.getDbName()
                : sourceDefaults.catalog();
        Map<String, Object> nodeRelation = new LinkedHashMap<>();
        nodeRelation.put("alias", table.getTableName());
        nodeRelation.put("schema_name", resolvedSchema);
        nodeRelation.put("database", resolvedDatabase);
        result.put("node_relation", nodeRelation);
        // 소스의 기본 schema(DB-C7) — schema 없이 쓴 물리 이름이 이 소스의 테이블 둘에 맞을 때 DB 처럼 이쪽을 고른다(SL-I2).
        result.put("source_schema", sourceDefaults.schema());

        result.put(ManifestColumns.ACTIVE, activeColumns.stream()
                .map(this::serializeColumn)
                .filter(Objects::nonNull)
                .toList());
        // 내려간 열에 남은 Masking·암호화 값은 계속 건다 — 허용 모드에서는 그 열이 실행될 수 있다. 물리 이름도 싣는다:
        // 그 이름으로 쓴 저장 문장이 다른 열의 semantic 이름에 가로채이면 안 된다(SL-A1).
        List<Map<String, Object>> inactive = inactiveColumns.stream()
                .map(this::serializeInactiveColumn)
                .filter(Objects::nonNull)
                .toList();
        if (!inactive.isEmpty()) {
            result.put(ManifestColumns.INACTIVE, inactive);
        }

        // access_rules — 권한 셰이핑이 semantic table 의 access_rules 리스트 [{type, enforcement, expression}, ...] 로
        // 읽어 셰이핑. 규칙 없으면 생략 (셰이핑의 빈 rls skip 과 정합).
        List<Map<String, Object>> accessRuleList = serializeAccessRules(accessRules);
        if (!accessRuleList.isEmpty()) {
            result.put(AccessRuleType.MANIFEST_KEY, accessRuleList);
        }

        return result;
    }

    /** expression 이 blank 이거나 ruleType·enforcement 가 null 인 행은 <b>조용히 건너뛴다</b>. */
    private List<Map<String, Object>> serializeAccessRules(List<SemanticAccessRule> accessRules) {
        if (accessRules == null || accessRules.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>(accessRules.size());
        for (SemanticAccessRule r : accessRules) {
            String expr = Strings.blankToNull(r.getExpression());
            if (expr == null || r.getRuleType() == null || r.getEnforcement() == null) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", r.getRuleType().token());
            m.put("enforcement", r.getEnforcement().token());
            m.put("expression", expr);
            String condition = Strings.blankToNull(r.getCondition());
            if (condition != null) {
                m.put("condition", condition);
            }
            String description = Strings.blankToNull(r.getDescription());
            if (description != null) {
                m.put("description", description);
            }
            out.add(m);
        }
        return out;
    }

    private Map<String, Object> serializeColumn(SemanticColumn e) {
        String identity = SemanticIdentityHelper.forColumn(e);
        if (identity == null) {
            log.warn("[serializeColumn] skip — semantic column has neither name nor column, columnId={}", e.getColumnId());
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", identity);
        m.put("visibility", e.getVisibility() != null ? e.getVisibility().name() : null);
        m.put("type", e.getType());
        m.put("label", e.getLabel());
        m.put("description", Strings.blankToNull(e.getDescription()));
        m.put("column", Strings.blankToNull(e.getColumn()));
        // 암호화 정책명 — 조건 방향(감싸기)과 출력 방향(복호화 목록)이 각각 하나씩만 읽는다.
        m.put("enc_key", Strings.blankToNull(e.getEncKey()));
        m.put("dec_key", Strings.blankToNull(e.getDecKey()));
        // Masking 표시 — 결과 Masking 이 셰이핑과 같은 manifest 를 읽는다.
        m.put("mask_level", e.getMaskLevel().name());
        m.put("mask_format", e.getMaskFormat() != null ? e.getMaskFormat().token() : null);
        m.put("mask_policy", e.getMaskPolicy());
        return m;
    }

    private Map<String, Object> serializeInactiveColumn(SemanticColumn e) {
        String identity = SemanticIdentityHelper.forColumn(e);
        if (identity == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", identity);
        m.put("visibility", e.getVisibility().name());
        m.put("column", Strings.blankToNull(e.getColumn()));
        m.put("enc_key", Strings.blankToNull(e.getEncKey()));
        m.put("dec_key", Strings.blankToNull(e.getDecKey()));
        m.put("mask_level", e.getMaskLevel().name());
        m.put("mask_format", e.getMaskFormat() != null ? e.getMaskFormat().token() : null);
        m.put("mask_policy", e.getMaskPolicy());
        return m;
    }

    private List<Map<String, Object>> serializeExpressions(List<SemanticExpression> expressions) {
        return expressions.stream().map(m -> {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("name", m.getName());
            result.put("expr", Strings.blankToNull(m.getExpr()));
            // 켜진 것만 싣는다 — 꺼진 expression 은 manifest 모양이 예전과 같다.
            if (m.isReferenceable()) result.put("referenceable", true);
            return result;
        }).toList();
    }

    private Map<String, Object> serializeJoinGraph(List<SemanticJoin> joins) {
        if (joins.isEmpty()) {
            return null;
        }

        List<Map<String, Object>> edges = joins.stream().map(j -> {
            Map<String, Object> edge = new LinkedHashMap<>();
            edge.put("name", j.getName());
            edge.put("expr", j.getExpr());
            return edge;
        }).toList();

        return Map.of("edges", edges);
    }

}
