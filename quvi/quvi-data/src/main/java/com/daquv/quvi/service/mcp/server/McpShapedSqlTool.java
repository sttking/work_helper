package com.daquv.quvi.service.mcp.server;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 화면의 SQL 편집기가 "적용된 규칙으로 본 SQL"(CW-C16)을 열 때 부르는 도구 — 이 사람의 Access Rule 이 걸린 채 DB 로 나갈 문장을 보이기만
 * 하고 돌리지 않는다. {@code /db-browse/shaped-sql} 과 같은 {@link DbBrowseService#shapedSql} 이라 두 길의 답이 같다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpShapedSqlTool implements McpScreenTool {

    public static final String NAME = "ShapedSql";
    public static final String UI_URI = "ui://quvi-data/shaped-sql";
    static final String ARG_SQL = "sql";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final DbBrowseService dbBrowseService;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String uiResourceUri() {
        return UI_URI;
    }

    @Override
    public String description() {
        return "For the web screen only. Returns the statement the person's SQL would send to the database with their own "
                + "Access Rules applied, the rules that entered it and any placeholder left unfilled. It never runs the SQL.";
    }

    @Override
    public ObjectNode inputSchema() {
        ObjectNode sql = MAPPER.createObjectNode().put("type", "string")
                .put("description", "The SQL as written in the editor, before any Access Rule is applied.");
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        schema.putObject("properties").set(ARG_SQL, sql);
        schema.putArray("required").add(ARG_SQL);
        schema.put("additionalProperties", false);
        return schema;
    }

    @Override
    public JsonNode call(String userId, Map<String, Object> arguments) {
        String sql = Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_SQL));
        if (sql == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_SQL + "' is required");
        }
        // 소스를 고르는 인자가 없다 — 화면에는 소스 선택이 없고, 이 사람의 범위가 정한 기본 소스로 본다.
        return MAPPER.valueToTree(dbBrowseService.shapedSql(userId, null, sql));
    }
}
