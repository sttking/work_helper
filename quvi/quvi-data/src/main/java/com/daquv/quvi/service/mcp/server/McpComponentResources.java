package com.daquv.quvi.service.mcp.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sl.manifest.CitationStrippingLoader;
import com.daquv.quvi.service.sl.manifest.SemanticLayerAddress;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.AccessColumnVisibility;
import com.daquv.quvi.service.sql.access.AccessDenial;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Semantic Table·Semantic Column·Expression·Join 의 주소({@link SemanticLayerAddress})를 {@code resources/list}·
 * {@code resources/templates/list}·{@code resources/read} 로 내는 자리.
 *
 * <p>계약: 읽은 값은 읽는 사람이 {@code GetTableSchema} 로 보는 것과 같은 걸러냄을 지난다 — 그 사람에게 닫힌 표, 가려진 컬럼, 그것을 쓰는
 * expression·join 은 없는 것이다 — 그 연결이 읽는 Version(연결의 Branch, 아니면 main)에서. 없는 주소·남의 Universe 의 주소·읽을 권한이
 * 없는 주소·정본이 아닌 철자는 모두 같은 「resource not found」이고 어느 쪽인지는 Audit Log 줄에만 남는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = {McpServer.PROPERTY_ENABLED, McpServer.PROPERTY_COMPONENT_ADDRESSES}, havingValue = "true")
public class McpComponentResources {

    static final String MIME = "application/json";

    // McpExportFiles 가 읽을 수 없는 주소를 남기는 줄과 같은 행동 이름 — 이 주소의 줄은 요약이 uri= 로 시작해 가려진다.
    private static final String ACTION = "resource.read";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final McpDataPlaneService dataPlane;
    private final SemanticService semanticService;
    private final SettingService settingService;
    private final ToolCallGate surfaceGate;
    private final AuditLogService auditLogService;

    public McpComponentResources(McpDataPlaneService dataPlane, SemanticService semanticService,
                                 SettingService settingService, ToolPolicyService toolPolicyService,
                                 AuditLogService auditLogService) {
        this.dataPlane = dataPlane;
        this.semanticService = semanticService;
        this.settingService = settingService;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
        this.auditLogService = auditLogService;
    }

    /** 이 사람이 읽는 표·expression·join 의 주소 — 컬럼은 그 표의 내용에 실려 오니 따로 싣지 않는다. */
    public void addTo(ArrayNode resources, McpSession session, String userId) {
        Optional<View> view = viewOf(session, userId);
        if (view.isEmpty()) {
            return;
        }
        long universe = view.get().universeId();
        for (Map<String, Object> table : tablesOf(view.get().manifest())) {
            String name = (String) table.get("name");
            entry(resources, SemanticLayerAddress.table(universe, name), name, text(table.get("description")));
        }
        for (Map<String, Object> expression : namedOf(view.get().manifest().get("expressions"))) {
            String name = (String) expression.get("name");
            entry(resources, SemanticLayerAddress.expression(universe, name), name, null);
        }
        for (Map<String, Object> join : namedOf(edgesOf(view.get().manifest()))) {
            String name = (String) join.get("name");
            entry(resources, SemanticLayerAddress.join(universe, name), name, null);
        }
    }

    public void templatesTo(ArrayNode templates) {
        template(templates, "table", "tables/{table}");
        template(templates, "column", "tables/{table}/columns/{column}");
        template(templates, "expression", "expressions/{name}");
        template(templates, "join", "joins/{name}");
    }

    /** @param uri {@link SemanticLayerAddress#serves} 가 참인 주소 */
    public McpSkillsResponder.Answer read(McpSession session, String userId, String uri) {
        Optional<SemanticLayerAddress.Parsed> parsed = SemanticLayerAddress.parse(uri);
        if (parsed.isEmpty()) {
            return refused(userId, uri, "not an address of this shape");
        }
        Optional<View> view = viewOf(session, userId);
        if (view.isEmpty()) {
            return refused(userId, uri, "the person reads no Semantic Layer here");
        }
        if (parsed.get().universeId() != view.get().universeId()) {
            return refused(userId, uri, "another Universe");
        }
        ObjectNode body = body(parsed.get(), view.get());
        if (body == null) {
            return refused(userId, uri, "not readable by this person");
        }
        auditLogService.recordAs(userId, ACTION, McpSurface.DATA.getServerName(), true, null, "uri=" + uri);
        ObjectNode result = MAPPER.createObjectNode();
        ObjectNode content = result.putArray("contents").addObject();
        content.put("uri", uri);
        content.put("mimeType", MIME);
        content.put("text", body.toString());
        return McpSkillsResponder.Answer.ok(result);
    }

    private ObjectNode body(SemanticLayerAddress.Parsed address, View view) {
        long universe = view.universeId();
        switch (address.kind()) {
            case TABLE: {
                Map<String, Object> table = tableNamed(view.manifest(), address.name());
                return table == null ? null : tableBody(view, table);
            }
            case COLUMN: {
                Map<String, Object> table = tableNamed(view.manifest(), address.table());
                Map<String, Object> column = table == null ? null : columnNamed(table, address.name());
                if (column == null) {
                    return null;
                }
                ObjectNode node = MAPPER.createObjectNode();
                node.put("uri", SemanticLayerAddress.column(universe, address.table(), address.name()));
                node.put("table", SemanticLayerAddress.table(universe, address.table()));
                putColumn(node, column);
                return node;
            }
            case EXPRESSION: {
                Map<String, Object> expression = named(view.manifest().get("expressions"), address.name());
                if (expression == null) {
                    return null;
                }
                ObjectNode node = MAPPER.createObjectNode();
                node.put("uri", SemanticLayerAddress.expression(universe, address.name()));
                node.put("name", address.name());
                node.put("expr", text(expression.get("expr")));
                node.put("referenceable", Boolean.TRUE.equals(expression.get("referenceable")));
                return node;
            }
            case JOIN: {
                Map<String, Object> join = named(edgesOf(view.manifest()), address.name());
                if (join == null) {
                    return null;
                }
                ObjectNode node = MAPPER.createObjectNode();
                node.put("uri", SemanticLayerAddress.join(universe, address.name()));
                node.put("name", address.name());
                node.put("expr", text(join.get("expr")));
                return node;
            }
            default:
                return null;
        }
    }

    private ObjectNode tableBody(View view, Map<String, Object> table) {
        String name = (String) table.get("name");
        ObjectNode node = MAPPER.createObjectNode();
        node.put("uri", SemanticLayerAddress.table(view.universeId(), name));
        node.put("name", name);
        String physical = SemanticNames.of(view.manifest()).physicalTable(name);
        if (physical != null) {
            node.put("physical", physical);
        }
        node.put("description", text(table.get("description")));
        ArrayNode columns = node.putArray("columns");
        for (Map<String, Object> column : mapsOf(table.get("columns"))) {
            if (!(column.get("name") instanceof String columnName)) {
                continue;
            }
            ObjectNode item = columns.addObject();
            item.put("uri", SemanticLayerAddress.column(view.universeId(), name, columnName));
            putColumn(item, column);
        }
        return node;
    }

    private static void putColumn(ObjectNode node, Map<String, Object> column) {
        node.put("name", (String) column.get("name"));
        node.put("type", text(column.get("type")));
        node.put("description", text(column.get("description")));
    }

    private Optional<View> viewOf(McpSession session, String userId) {
        // 이 값은 GetTableSchema 가 내는 값과 같으니 그 도구가 이 사람에게 닫혀 있으면 이 주소도 닫힌다.
        if (!surfaceGate.check(userId, ToolName.GET_TABLE_SCHEMA.wire()).allowed()) {
            return Optional.empty();
        }
        try {
            Long universeId = settingService.universeIdOf(userId);
            Long versionId = dataPlane.versionReadBy(session, userId);
            if (universeId == null || versionId == null) {
                return Optional.empty();
            }
            Map<String, Object> manifest = new CitationStrippingLoader(userId, semanticService, versionId)
                    .loadSemanticLayer();
            RequestAttributes attributes = RequestAttributeContext.current();
            manifest = AccessDenial.withoutDenied(manifest, attributes);
            manifest = AccessColumnVisibility.withNarrowedColumns(manifest, attributes);
            return Optional.of(new View(universeId, manifest));
        } catch (RuntimeException e) {
            // 읽지 못한 이유를 밖에 내지 않는다 — 없는 주소와 같은 답이다.
            log.warn("MCP resources: Semantic Layer 를 읽지 못했다 (userId={}): {}", userId, e.toString());
            return Optional.empty();
        }
    }

    private record View(long universeId, Map<String, Object> manifest) {}

    // SELECT 할 컬럼이 없는 표는 GetTableSchema 가 질의 소비자에게 걷는다 — 같은 판정으로 없는 것이다.
    private static List<Map<String, Object>> tablesOf(Map<String, Object> manifest) {
        List<Map<String, Object>> visible = new ArrayList<>();
        for (Map<String, Object> table : mapsOf(manifest.get("semantic_tables"))) {
            if (table.get("name") instanceof String && SemanticSchemaBuilder.hasQueryableColumns(table)) {
                visible.add(table);
            }
        }
        return visible;
    }

    private static Map<String, Object> tableNamed(Map<String, Object> manifest, String name) {
        for (Map<String, Object> table : tablesOf(manifest)) {
            if (name.equals(table.get("name"))) {
                return table;
            }
        }
        return null;
    }

    private static Map<String, Object> columnNamed(Map<String, Object> table, String name) {
        for (Map<String, Object> column : mapsOf(table.get("columns"))) {
            if (name.equals(column.get("name"))) {
                return column;
            }
        }
        return null;
    }

    // 이름이 없는 expression·join 은 주소가 없다 — 이름이 주소의 끝이다.
    private static List<Map<String, Object>> namedOf(Object items) {
        List<Map<String, Object>> named = new ArrayList<>();
        for (Map<String, Object> item : mapsOf(items)) {
            if (item.get("name") instanceof String name && !name.isBlank()) {
                named.add(item);
            }
        }
        return named;
    }

    private static Map<String, Object> named(Object items, String name) {
        for (Map<String, Object> item : namedOf(items)) {
            if (name.equals(item.get("name"))) {
                return item;
            }
        }
        return null;
    }

    private static Object edgesOf(Map<String, Object> manifest) {
        return manifest.get("join_graph") instanceof Map<?, ?> graph ? graph.get("edges") : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mapsOf(Object items) {
        List<Map<String, Object>> maps = new ArrayList<>();
        if (items instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    maps.add((Map<String, Object>) map);
                }
            }
        }
        return maps;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static void entry(ArrayNode resources, String uri, String name, String description) {
        ObjectNode card = resources.addObject();
        card.put("uri", uri);
        card.put("name", name);
        if (description != null) {
            card.put("description", description);
        }
        card.put("mimeType", MIME);
    }

    private static void template(ArrayNode templates, String name, String path) {
        ObjectNode card = templates.addObject();
        card.put("uriTemplate", SemanticLayerAddress.SCHEME + "{universeId}/" + path);
        card.put("name", name);
        card.put("mimeType", MIME);
    }

    private McpSkillsResponder.Answer refused(String userId, String uri, String reason) {
        auditLogService.recordAs(userId, ACTION, McpSurface.DATA.getServerName(), false, reason, "uri=" + uri);
        return McpSkillsResponder.Answer.error(McpServer.ERR_RESOURCE_NOT_FOUND, "Resource not found: " + uri);
    }
}
