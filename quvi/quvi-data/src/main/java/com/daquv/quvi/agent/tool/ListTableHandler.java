package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.agent.nl2sql.tool.SemanticReadContext;
import com.daquv.quvi.service.sql.access.AccessColumnVisibility;
import com.daquv.quvi.service.sql.access.AccessDenial;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.agent.tool.dto.ListTableArgs;
import com.daquv.quvi.service.sl.manifest.SemanticLayerAddress;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ListTables — 읽을 수 있는 table 목록을 {name, description} 으로. 어느 version 을 읽고 무엇을 가리는지는
 * {@link SemanticReadContext} 가 정한다: 편집 표면은 편집 중인 version 의 전부를, 질의 표면은 그 사람의 main 에서 그 사람에게
 * 닫힌 표를 뺀 것을 본다.
 *
 * <p>manifest({@link SemanticLayerLoader})를 재사용해 NL2SQL SQL 에이전트가 보는 catalog view 와
 * 동일한 semantic table 집합을 노출한다.
 */
@Slf4j
public class ListTableHandler extends AbstractToolHandler<AgentDomainState, ListTableArgs> {

    private final SemanticReadContext readContext;

    public ListTableHandler(SemanticReadContext readContext) {
        super(ListTableArgs.class);
        this.readContext = readContext;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.LIST_TABLES.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    @SuppressWarnings("unchecked")
    protected String handle(AgentDomainState state, String toolName, ListTableArgs args) {
        Long versionId = readContext.versionId(state);
        SemanticLayerLoader loader = readContext.loader(versionId);
        if (loader == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        Map<String, Object> manifest = loader.loadSemanticLayer();
        List<String> visible = null;
        if (readContext.hidesUnqueryableTables() && state != null) {
            // 질의 소비자 — GetTableSchema 와 같은 걸러냄. 목록에 보인 표가 상세에서 unknown 이 되면 agent 가 헤맨다.
            RequestAttributes attributes = state.agentContext().getRequestAttributes();
            manifest = AccessDenial.withoutDenied(manifest, attributes);
            manifest = AccessColumnVisibility.withNarrowedColumns(manifest, attributes);
        }
        List<Map<String, Object>> semanticTables =
                (List<Map<String, Object>>) manifest.getOrDefault("semantic_tables", List.of());
        if (readContext.hidesUnqueryableTables() && state != null) {
            List<String> names = new ArrayList<>();
            for (Map<String, Object> table : semanticTables) {
                if (table.get("name") != null) names.add(table.get("name").toString());
            }
            visible = SemanticSchemaBuilder.retainQueryable(manifest, names);
        }
        String query = args == null || args.query() == null ? "" : args.query().trim().toLowerCase(Locale.ROOT);

        List<Map<String, Object>> tables = new ArrayList<>(semanticTables.size());
        for (Map<String, Object> table : semanticTables) {
            Object name = table.get("name");
            if (name == null) continue;
            if (visible != null && !visible.contains(name.toString())) continue;
            Object description = table.get("description");
            if (!query.isEmpty() && !name.toString().toLowerCase(Locale.ROOT).contains(query)
                    && (description == null || !description.toString().toLowerCase(Locale.ROOT).contains(query))) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("description", description);
            if (readContext.addressUniverseId() != null) {
                item.put("uri", SemanticLayerAddress.table(readContext.addressUniverseId(), name.toString()));
            }
            tables.add(item);
        }

        return ToolResponse.success(Map.of("tables", tables, "count", tables.size()));
    }
}
