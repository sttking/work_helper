package com.daquv.quvi.agent.nl2sql.tool;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.nl2sql.tool.dto.GetTableSchemaArgs;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.service.sl.manifest.ManifestColumns;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrievalApplier;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticLayerAddress;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sql.access.AccessColumnVisibility;
import com.daquv.quvi.service.sql.access.AccessDenial;
import com.daquv.quvi.service.sql.access.AccessDisclosure;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.text.similarity.LevenshteinDistance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

/**
 * SL 상세 조회 — 요청 table 의 element(컬럼)와 그 table 을 참조하는 등록 expression·join 을 한
 * 응답에 담는다. 도구 signature 는 {@link GetTableSchemaArgs} javadoc 참조.
 *
 * <p><b>소비자가 둘이다 — 질의와 편집.</b> 질의 에이전트가 SQL 을 쓰기 전에 묻는 것과 운영자
 * 에이전트가 SL 을 고치기 전에 묻는 것이 같은 질문이라 도구도 하나다. 둘이 갈리는 것(읽을 version,
 * 좁히기)은 전부 {@link SemanticReadContext} 에 있고 이 클래스엔 없다.
 *
 * <p><b>함정</b>: 편집 소비자에게 응답을 좁히면 안 된다. 안 보인 expression 은 agent 가 있는 줄 모른 채
 * 같은 것을 새로 만들거나 지금 값을 보지 않고 고친다 — 좁히기를 끄는 것은 프롬프트 절약 포기가 아니라 안전
 * 요건이다. {@code narrowingQuery} 가 blank 면 top-K 는 꺼지고 cross-table 누출을 걷는 scope
 * 필터만 남는다.
 *
 * <p>응답 포맷은 {@link SemanticSchemaBuilder} 가 빌드하며 SQL_AGENT 프롬프트의 {table_schema}
 * 치환도 같은 helper 를 쓴다 — 프롬프트 시점과 도구 호출 시점의 노출이 갈리지 않는다.
 */
@Slf4j
public class GetTableSchemaHandler extends AbstractToolHandler<AgentDomainState, GetTableSchemaArgs> {

    public static final String TOOL_NAME = ToolName.GET_TABLE_SCHEMA.wire();

    private static final ObjectMapper OBJECT_MAPPER = JsonMappers.DEFAULT;
    private static final LevenshteinDistance LEVENSHTEIN = LevenshteinDistance.getDefaultInstance();
    private static final int MAX_SUGGESTIONS = 3;

    private final SemanticReadContext readContext;
    private final ExpressionRetrievalApplier expressionRetrievalApplier;

    public GetTableSchemaHandler(SemanticReadContext readContext) {
        this(readContext, null);
    }

    public GetTableSchemaHandler(SemanticReadContext readContext,
                                  ExpressionRetrievalApplier expressionRetrievalApplier) {
        super(GetTableSchemaArgs.class);
        this.readContext = readContext;
        this.expressionRetrievalApplier = expressionRetrievalApplier;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.GET_TABLE_SCHEMA.matches(toolName);
    }

    // SQL agent 에서 state 에 남기는 노출·검색 기록은 잠그며 쌓인다.
    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(AgentDomainState agentState, String toolName, GetTableSchemaArgs args) throws Exception {
        Long versionId = readContext.versionId(agentState);
        SemanticLayerLoader loader = readContext.loader(versionId);
        if (loader == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "semantic layer version is not set");
        }

        List<String> requested = args != null ? args.requestedTables() : null;
        Map<String, Object> manifest = loader.loadSemanticLayer();
        RequestAttributes attributes = null;
        // 이번 요청자에게 닫힌 semantic table 은 질의 소비자에게 없는 것으로 보인다 — 이름을 콕 집어 물으면
        // unknownTables 로 돌아가고, 그건 오타에 대한 답과 같다(그래서 실재를 알리지 않는다).
        // 편집 소비자는 그대로 본다: 운영자가 자기가 건 규칙 때문에 semantic table 을 못 보게 되면 안 된다.
        if (readContext.hidesUnqueryableTables() && agentState != null) {
            attributes = agentState.agentContext().getRequestAttributes();
            manifest = AccessDenial.withoutDenied(manifest, attributes);
            // 열 권한이 채워진 배포는 보이는 컬럼을 quvi-data 가 안다 — 그러면 목록 밖 컬럼을 내줄 이유가
            // 없다. 제한이 있다는 사실은 아래 규칙 표시가 계속 알린다(그 사실까지 숨기면
            // "그런 컬럼 없음" 을 자기 SQL 탓으로 읽는 루프가 돌아온다).
            manifest = AccessColumnVisibility.withNarrowedColumns(manifest, attributes);
        }
        // physical 이름으로 물어도 그 table 이다 — 걸러 낸 manifest 로 푸므로 닫힌 table 의 physical 이름은 안 풀리고
        // 오타와 같은 unknown 이 된다.
        List<String> lookup = SemanticSchemaBuilder.resolveTableNames(manifest, requested);
        // SELECT 할 컬럼이 없는 표는 질의 소비자에게 조립 전에 걷는다 — 목록에서 가린 표를 이름으로
        // 콕 집어 물으면 도로 보이던 자리다. 편집 소비자는 그대로 본다(위 함정).
        Map<String, Object> schema = SemanticSchemaBuilder.build(manifest,
                readContext.hidesUnqueryableTables()
                        ? SemanticSchemaBuilder.retainQueryable(manifest, lookup)
                        : lookup);

        if (readContext.showsAccessRulesAndMasking()) {
            withAccessRulesAndMasking(schema, manifest);
        } else if (readContext.hidesUnqueryableTables()) {
            withAccessRuleTags(schema, manifest, attributes);
        }

        if (expressionRetrievalApplier != null && agentState != null) {
            // query 가 blank 면 top-K 좁히기는 건너뛰고 scope 필터만 돈다 — 편집 소비자가 이 경로다.
            String query = readContext.narrowingQuery(agentState);
            expressionRetrievalApplier.apply(schema, versionId, agentState.getUserId(),
                    query, readContext.sqlAnalysis(versionId), null, null);
        }

        // 빈 성공 응답은 "등록된 표가 없다" 로 읽힌다 — 비운 요청이 아무것도 못 받았으면 오류로 되돌린다.
        if ((requested == null || requested.isEmpty()) && !hasAnyTable(schema)) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "tables is empty — call again with the table names to look up, taken from the table list");
        }

        // 후보는 이 요청자에게 보이는 표에서만 뽑는다 — 위에서 걷은 manifest 를 써야 닫힌 표 이름이
        // 후보로 새지 않는다(닫힌 표를 오타와 같은 답으로 돌려주는 이유가 그것이다).
        List<String> visibleTables = semanticTableNames(manifest);
        if (readContext.hidesUnqueryableTables()) {
            visibleTables = SemanticSchemaBuilder.retainQueryable(manifest, visibleTables);
        }
        SemanticNames names = SemanticNames.of(manifest);
        List<String> candidates = new ArrayList<>(visibleTables);
        candidates.addAll(names.physicalTableNames(visibleTables));
        schema = withUnknownTables(requested, schema, candidates, names, manifest);
        if (readContext.addressUniverseId() != null) {
            withAddresses(schema, readContext.addressUniverseId());
        }

        log.debug("GetTableSchema 응답 - 요청 {}개", requested != null ? requested.size() : 0);
        return OBJECT_MAPPER.writeValueAsString(schema);
    }

    // 이름이 없는 expression·join 은 주소가 없다 — 이름이 주소의 끝이다.
    private static void withAddresses(Map<String, Object> schema, long universeId) {
        for (Map<String, Object> group : SemanticSchemaBuilder.groupsOf(schema)) {
            for (Map<String, Object> table : mapsOf(group.get("tables"))) {
                if (!(table.get("name") instanceof String tableName)) continue;
                table.put("uri", SemanticLayerAddress.table(universeId, tableName));
                for (Map<String, Object> column : mapsOf(table.get("columns"))) {
                    if (column.get("name") instanceof String columnName) {
                        column.put("uri", SemanticLayerAddress.column(universeId, tableName, columnName));
                    }
                }
            }
            for (Map<String, Object> expression : mapsOf(group.get("expressions"))) {
                if (expression.get("name") instanceof String name && !name.isBlank()) {
                    expression.put("uri", SemanticLayerAddress.expression(universeId, name));
                }
            }
            for (Map<String, Object> join : mapsOf(group.get("joins"))) {
                if (join.get("name") instanceof String name && !name.isBlank()) {
                    join.put("uri", SemanticLayerAddress.join(universeId, name));
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mapsOf(Object list) {
        return list instanceof List<?> items ? (List<Map<String, Object>>) items : List.of();
    }

    // SQL 을 쓰는 agent 가 첫 문장 전에 규칙이 걸린다는 사실을 안다 — 모르면 줄어든 결과나 "그런 컬럼 없음" 을 자기 SQL 탓으로
    // 읽고 같은 문장을 고쳐 쓴다. 표현식은 싣지 않는다 — 보면 같은 조건을 SQL 에 또 쓰고, 이 응답은 밖의 client 로도 나간다.
    private static void withAccessRuleTags(Map<String, Object> schema, Map<String, Object> manifest,
                                           RequestAttributes attributes) {
        Map<String, Map<?, ?>> tablesByName = tablesByName(manifest);
        for (Map<String, Object> group : SemanticSchemaBuilder.groupsOf(schema)) {
            for (Map<String, Object> table : mapsOf(group.get("tables"))) {
                List<Map<String, Object>> tags = AccessDisclosure.ofTable(
                        tablesByName.get(String.valueOf(table.get("name"))), attributes);
                if (tags != null) table.put("accessRules", tags);
            }
        }
    }

    private static Map<String, Map<?, ?>> tablesByName(Map<String, Object> manifest) {
        Map<String, Map<?, ?>> tablesByName = new LinkedHashMap<>();
        if (manifest.get("semantic_tables") instanceof List<?> tables) {
            for (Object t : tables) {
                if (t instanceof Map<?, ?> m && m.get("name") instanceof String name) tablesByName.put(name, m);
            }
        }
        return tablesByName;
    }

    // 지금 값이 있는 칸만 싣는다 — 대부분의 표·컬럼에는 없어, 빈 칸까지 실으면 모든 응답이 그만큼 길어진다.
    private static void withAccessRulesAndMasking(Map<String, Object> schema, Map<String, Object> manifest) {
        Map<String, Map<?, ?>> tablesByName = tablesByName(manifest);
        for (Map<String, Object> group : SemanticSchemaBuilder.groupsOf(schema)) {
            if (!(group.get("tables") instanceof List<?> tables)) continue;
            for (Object t : tables) {
                if (!(t instanceof Map<?, ?> raw)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> table = (Map<String, Object>) raw;
                Map<?, ?> source = tablesByName.get(String.valueOf(table.get("name")));
                if (source == null) continue;
                List<?> rules = AccessRuleType.rulesOf(source);
                if (rules != null && !rules.isEmpty()) table.put("accessRules", rules);
                Map<String, Map<?, ?>> columnsByName = new LinkedHashMap<>();
                for (Map<String, Object> c : ManifestColumns.active(source)) {
                    if (c.get("name") instanceof String name) columnsByName.put(name, c);
                }
                if (!(table.get("columns") instanceof List<?> columns)) continue;
                for (Object c : columns) {
                    if (!(c instanceof Map<?, ?> rawColumn)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> column = (Map<String, Object>) rawColumn;
                    Map<?, ?> element = columnsByName.get(String.valueOf(column.get("name")));
                    if (element != null) withMasking(column, element);
                }
            }
        }
    }

    private static void withMasking(Map<String, Object> column, Map<?, ?> element) {
        MaskLevel level = MaskLevel.of(element.get("mask_level") instanceof String s ? s : null);
        if (level != MaskLevel.NONE) {
            column.put("maskLevel", level.name());
            column.put("maskFormat", MaskFormat.of(element.get("mask_format") instanceof String s ? s : null).token());
        }
        putIfPresent(column, "maskPolicy", element.get("mask_policy"));
        putIfPresent(column, "encryptionKeyName", element.get("enc_key"));
        putIfPresent(column, "decryptionKeyName", element.get("dec_key"));
    }

    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value instanceof String s && !s.isBlank()) target.put(key, s);
    }

    /**
     * 어느 묶음에도 안 잡힌 요청 이름을 응답에 남긴다. 없으면 원본 그대로 — 오타 하나가 "등록된 게
     * 없다"는 응답으로 보이면 에이전트가 없는 expr 을 지어낸다.
     *
     * <p>질의 컬럼이 없어 걷어낸 표도 여기 실린다. 질의 소비자에게 그 표는 없는 것과 같고, 이름을
     * 여기 남기는 것이 그 사실을 말하는 자리다 — 응답에서 통째로 사라지면 지어내기가 다시 시작된다.
     *
     * <p>{@code candidates} 는 이 요청자에게 보이는 표 이름이어야 한다 — 이름 제안이 그 밖의 표를
     * 꺼내면 닫힌 표를 모르는 표로 답하던 것이 무너진다.
     */
    private static Map<String, Object> withUnknownTables(List<String> requested, Map<String, Object> schema,
            List<String> candidates, SemanticNames names, Map<String, Object> manifest) {
        if (requested == null || requested.isEmpty()) {
            return schema;
        }
        Set<String> present = presentTableNames(schema);
        // 응답에 실린 table 은 그 physical 이름도 후보가 아니다 — 이미 받은 table 을 다른 이름으로 제안하게 된다.
        Set<String> exclude = new HashSet<>(present);
        exclude.addAll(names.physicalTableNames(present));
        List<String> unknown = new ArrayList<>();
        Map<String, List<String>> suggestions = new LinkedHashMap<>();
        for (String table : requested) {
            if (table == null || table.isBlank()) continue;
            String resolved = SemanticSchemaBuilder.resolveTableNames(manifest, List.of(table)).get(0);
            if (present.contains(table) || present.contains(resolved)) continue;
            unknown.add(table);
            List<String> similar = similarNames(table, candidates, exclude);
            if (!similar.isEmpty()) suggestions.put(table, similar);
        }
        if (unknown.isEmpty()) {
            return schema;
        }
        Map<String, Object> withUnknown = new LinkedHashMap<>(schema);
        withUnknown.put("unknownTables", unknown);
        if (!suggestions.isEmpty()) {
            withUnknown.put("didYouMean", suggestions);
        }
        return withUnknown;
    }

    /** 대소문자만 다른 이름이 먼저, 그다음 편집 거리 순. 이미 응답에 실린 표는 후보가 아니다. */
    static List<String> similarNames(String requested, List<String> candidates, Set<String> exclude) {
        String key = requested.toLowerCase(Locale.ROOT);
        // 이름 길이의 1/3 까지만 오타로 본다 — 짧은 한글 이름은 한 글자만 달라도 전혀 다른 표다.
        int threshold = Math.max(1, key.length() / 3);
        record Scored(String name, int distance) {}
        List<Scored> scored = new ArrayList<>();
        for (String name : candidates) {
            if (exclude.contains(name)) continue;
            int distance = LEVENSHTEIN.apply(key, name.toLowerCase(Locale.ROOT));
            if (distance <= threshold) scored.add(new Scored(name, distance));
        }
        return scored.stream()
                .sorted(Comparator.comparingInt(Scored::distance))
                .limit(MAX_SUGGESTIONS)
                .map(Scored::name)
                .toList();
    }

    private static Set<String> presentTableNames(Map<String, Object> schema) {
        Set<String> present = new HashSet<>();
        for (Map<String, Object> group : SemanticSchemaBuilder.groupsOf(schema)) {
            if (!(group.get("tables") instanceof List<?> tables)) continue;
            for (Object t : tables) {
                if (t instanceof Map<?, ?> tm && tm.get("name") != null) {
                    present.add(String.valueOf(tm.get("name")));
                }
            }
        }
        return present;
    }

    private static boolean hasAnyTable(Map<String, Object> schema) {
        return !presentTableNames(schema).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static List<String> semanticTableNames(Map<String, Object> manifest) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> semanticTable : (List<Map<String, Object>>) manifest.getOrDefault(
                "semantic_tables", List.of())) {
            if (semanticTable.get("name") instanceof String name) names.add(name);
        }
        return names;
    }
}
