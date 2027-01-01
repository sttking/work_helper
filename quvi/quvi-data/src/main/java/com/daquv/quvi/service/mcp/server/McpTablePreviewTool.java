package com.daquv.quvi.service.mcp.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 표 미리보기가 한 쪽을 읽을 때 부르는 도구 — 정렬과 컬럼 필터까지 걸어 이 사람의 Access Rule·Masking 으로 읽는다.
 * 테이블은 Semantic Layer 이름으로 받아 {@link McpScreenTables} 가 소스·DB 이름으로 풀고, 그 자리에 대해 {@code /db-browse/preview} 와
 * 같은 {@link DbBrowseService#preview} 라 두 길의 답이 같다. 필터 값은 그 안에서 바인딩된다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpTablePreviewTool implements McpScreenTool {

    public static final String NAME = "TablePreview";
    public static final String UI_URI = "ui://quvi-data/table-preview";
    static final String ARG_TABLE = "table";
    static final String ARG_LIMIT = "limit";
    static final String ARG_OFFSET = "offset";
    static final String ARG_SORT = "sort";
    static final String ARG_FILTERS = "filters";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final DbBrowseService dbBrowseService;
    private final McpScreenTables screenTables;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "Shows one table's rows to the person on a screen: one page of the table as the person, with their own Access "
                + "Rules and Masking, optionally sorted by one column and narrowed to picked values of columns. Use it when "
                + "the person asks to see a table. The rows go to the screen only; what you get back is the page's "
                + "columns and row count. `truncated` is true when more rows follow; the screen reads on by itself.";
    }

    @Override
    public String uiResourceUri() {
        return UI_URI;
    }

    @Override
    public JsonNode summary(JsonNode data) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("table", data.path("tableName").asText(""));
        ArrayNode columns = out.putArray("columns");
        data.path("columns").forEach(c -> columns.add(c.path("name").asText("")));
        out.put("rowsInPage", data.path("rows").size());
        out.put("truncated", data.path("truncated").asBoolean(false));
        out.put("accessApplied", data.path("accessApplied").asBoolean(false));
        out.put("notice", "The person sees the rows on a screen beside your answer. Do not write them out; say what the "
                + "table is for and offer to filter or aggregate it.");
        return out;
    }

    @Override
    public ObjectNode inputSchema() {
        return previewSchema();
    }

        static ObjectNode previewSchema() {
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject(ARG_TABLE).put("type", "string")
                .put("description", "The table to read, by its Semantic Layer name as ListTables shows it. Its DB Source "
                        + "and database name come from the Semantic Layer.");
        properties.putObject(ARG_LIMIT).put("type", "integer").put("minimum", 1)
                .put("description", "Rows in this page. Omit it for the screen's page size; a larger one is capped.");
        properties.putObject(ARG_OFFSET).put("type", "integer").put("minimum", 0)
                .put("description", "Rows to skip before this page.");
        ObjectNode sort = properties.putObject(ARG_SORT).put("type", "object")
                .put("description", "Sort by one column (its Semantic Layer name or the name a page's `columns` shows); "
                        + "`direction` is \"desc\" for descending, anything else ascending.");
        ObjectNode sortProperties = sort.putObject("properties");
        sortProperties.putObject("column").put("type", "string");
        sortProperties.putObject("direction").put("type", "string").putArray("enum").add("asc").add("desc");
        sort.putArray("required").add("column");
        sort.put("additionalProperties", false);
        ObjectNode filter = properties.putObject(ARG_FILTERS).put("type", "array")
                .put("description", "Keep only rows whose column, compared as text, is one of `values` — or NULL when "
                        + "`includeNull`. Filters on different columns all apply.")
                .putObject("items").put("type", "object");
        ObjectNode filterProperties = filter.putObject("properties");
        filterProperties.putObject("column").put("type", "string");
        filterProperties.putObject("values").put("type", "array").putObject("items").put("type", "string");
        filterProperties.putObject("includeNull").put("type", "boolean");
        filter.putArray("required").add("column");
        filter.put("additionalProperties", false);
        schema.putArray("required").add(ARG_TABLE);
        schema.put("additionalProperties", false);
        return schema;
    }

    @Override
    public JsonNode call(String userId, Map<String, Object> arguments) {
        String table = Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_TABLE));
        if (table == null) {
            throw invalid("'" + ARG_TABLE + "' is required");
        }
        Integer limit = integer(arguments, ARG_LIMIT);
        Integer offset = integer(arguments, ARG_OFFSET);
        TablePreviewRequest.SortSpec sort = sort(arguments.get(ARG_SORT));
        List<TablePreviewRequest.ColumnFilter> filters = filters(arguments.get(ARG_FILTERS));
        // 소스·DB 이름은 인자가 아니다 — 목록의 이름이 가리키는 Semantic Table 이 든다(ExecuteSql 이 소스를 정하는 것과 같다).
        McpScreenTables.Target target = screenTables.resolve(userId, table);
        TablePreviewRequest request = new TablePreviewRequest(target.universeSourceId(), target.table(), target.schema(),
                limit, offset,
                sort == null ? null : new TablePreviewRequest.SortSpec(target.column(sort.column()), sort.direction()),
                filters == null ? null : filters.stream().map(f -> new TablePreviewRequest.ColumnFilter(
                        target.column(f.column()), f.values(), f.includeNull())).toList());
        return MAPPER.valueToTree(dbBrowseService.preview(userId, request));
    }

    private static Integer integer(Map<String, Object> arguments, String name) {
        McpToolSupport.IntArg value = McpToolSupport.intArg(arguments, name);
        if (value.error() != null) {
            throw invalid(value.error());
        }
        return value.value();
    }

    static TablePreviewRequest.SortSpec sort(Object given) {
        if (given == null) {
            return null;
        }
        if (!(given instanceof Map<?, ?> sort) || !onlyKeys(sort, "column", "direction")
                || !(sort.get("column") instanceof String column) || column.isBlank()
                || sort.get("direction") != null && !(sort.get("direction") instanceof String)) {
            throw invalid("'" + ARG_SORT + "' is an object with a column name and an optional direction");
        }
        return new TablePreviewRequest.SortSpec(column, (String) sort.get("direction"));
    }

    static List<TablePreviewRequest.ColumnFilter> filters(Object given) {
        if (given == null) {
            return null;
        }
        if (!(given instanceof List<?> list)) {
            throw invalid("'" + ARG_FILTERS + "' is an array");
        }
        List<TablePreviewRequest.ColumnFilter> filters = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> filter) || !onlyKeys(filter, "column", "values", "includeNull")
                    || !(filter.get("column") instanceof String column) || column.isBlank()
                    || filter.get("includeNull") != null && !(filter.get("includeNull") instanceof Boolean)) {
                throw invalid("each filter is an object with a column name, its values and includeNull");
            }
            Object values = filter.get("values");
            List<String> texts = new ArrayList<>();
            if (values != null) {
                if (!(values instanceof List<?> valueList) || valueList.stream().anyMatch(v -> !(v instanceof String))) {
                    throw invalid("a filter's values are an array of text");
                }
                valueList.forEach(v -> texts.add((String) v));
            }
            filters.add(new TablePreviewRequest.ColumnFilter(column, texts, Boolean.TRUE.equals(filter.get("includeNull"))));
        }
        return filters;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, message);
    }

    // 바깥 인자는 McpScreenToolService 가 inputSchema 로 거르지만 안쪽 이름은 여기서 본다.
    private static boolean onlyKeys(Map<?, ?> given, String... names) {
        return given.keySet().stream().allMatch(key -> List.of(names).contains(key));
    }
}
