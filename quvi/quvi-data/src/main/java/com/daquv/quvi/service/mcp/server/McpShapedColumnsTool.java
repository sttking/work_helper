package com.daquv.quvi.service.mcp.server;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 화면의 SQL 편집기가 컬럼 후보를 좁힐 때 부르는 도구 — 이 사람의 Access Rule 이 걸린 테이블이 결과로 내는 컬럼 이름을 행 0개 조회의
 * 헤더에서 받는다. GetTableSchema 는 보이는 목록을 모르면 좁히지 않으므로 그 답만으로는 후보를 낼 수 없다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpShapedColumnsTool implements McpScreenTool {

    public static final String NAME = "ShapedColumns";
    static final String ARG_TABLES = "tables";
    // 규칙이 걸린 테이블마다 DB 를 한 번 조회한다 — 편집기가 GetTableSchema 에 한 번에 묻는 수와 같다.
    static final int MAX_TABLES = 20;

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final DbBrowseService dbBrowseService;
    private final McpScreenTables screenTables;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "For the web screen only. For each table, tells whether the person's own Access Rules apply to it "
                + "(`accessApplied`) and, when they do, the database names of the columns its result would have. An empty "
                + "`columns` there means none can be told. A table left out of the answer is not one the person can read. "
                + "It returns no rows.";
    }

    @Override
    public ObjectNode inputSchema() {
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        schema.putObject("properties").putObject(ARG_TABLES).put("type", "array")
                .put("minItems", 1).put("maxItems", MAX_TABLES)
                .put("description", "Tables by their Semantic Layer names, as ListTables shows them.")
                .putObject("items").put("type", "string");
        schema.putArray("required").add(ARG_TABLES);
        schema.put("additionalProperties", false);
        return schema;
    }

    @Override
    public JsonNode call(String userId, Map<String, Object> arguments) {
        ObjectNode out = MAPPER.createObjectNode();
        ArrayNode tables = out.putArray("tables");
        for (String name : tableNames(arguments.get(ARG_TABLES))) {
            Optional<List<String>> shaped;
            try {
                McpScreenTables.Target target = screenTables.resolve(userId, name);
                shaped = dbBrowseService.shapedColumnNames(userId, target.universeSourceId(), target.schema(),
                        target.table());
            } catch (RuntimeException e) {
                if (!McpToolSupport.isRefusal(e)) {
                    throw e;
                }
                // 테이블 하나의 거절로 같은 문장의 다른 테이블 후보까지 잃지 않게 그 테이블만 뺀다.
                continue;
            }
            ObjectNode table = tables.addObject().put("name", name).put("accessApplied", shaped.isPresent());
            if (shaped.isPresent()) {
                ArrayNode columns = table.putArray("columns");
                shaped.get().forEach(columns::add);
            }
        }
        return out;
    }

    private static Set<String> tableNames(Object given) {
        if (!(given instanceof List<?> list) || list.isEmpty() || list.size() > MAX_TABLES
                || list.stream().anyMatch(t -> !(t instanceof String name) || name.isBlank())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + ARG_TABLES + "' is an array of 1 to " + MAX_TABLES + " table names");
        }
        Set<String> names = new LinkedHashSet<>();
        list.forEach(name -> names.add((String) name));
        return names;
    }
}
