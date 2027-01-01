package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;

/**
 * 조건 하나가 {@code events/list} 에 서는 모양 — 운영자 화면의 미리보기와 client 가 받는 목록이 이 하나에서 나온다.
 */
public final class McpEventCatalog {

    private McpEventCatalog() {}

    /** 알림 하나에 싣는 행의 상한. */
    public static final int MAX_PAYLOAD_ROWS = 50;
    public static final String[] DELIVERY = {"poll", "push"};
    public static final String DELIVERY_WEBHOOK = "webhook";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /** @param webhook client 주소로의 webhook 을 내는 배포인가 */
    public static ObjectNode descriptorOf(McpEventCondition c, boolean webhook) {
        ObjectNode d = MAPPER.createObjectNode();
        d.put("name", c.getName());
        d.put("description", c.getDescription() == null ? "" : c.getDescription());
        ArrayNode delivery = d.putArray("delivery");
        for (String mode : DELIVERY) delivery.add(mode);
        if (webhook) delivery.add(DELIVERY_WEBHOOK);
        d.set("inputSchema", inputSchemaOf(c));
        d.set("payloadSchema", payloadSchemaOf(c));
        return d;
    }

    static ObjectNode inputSchemaOf(McpEventCondition c) {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        ArrayNode required = MAPPER.createArrayNode();
        for (McpEventCondition.Parameter p : c.getParameters()) {
            ObjectNode prop = props.putObject(p.getName());
            McpEventCondition.ParameterType type = p.getType() == null ? McpEventCondition.ParameterType.TEXT : p.getType();
            prop.put("type", type == McpEventCondition.ParameterType.NUMBER ? "number" : "string");
            if (type == McpEventCondition.ParameterType.DATE) prop.put("format", "date");
            if (p.getDescription() != null && !p.getDescription().isBlank()) prop.put("description", p.getDescription());
            String def = p.getDefaultValue();
            if (def != null && !def.isBlank()) {
                if (type == McpEventCondition.ParameterType.NUMBER) {
                    try {
                        prop.put("default", new BigDecimal(def.trim()));
                    } catch (NumberFormatException e) {
                        prop.put("default", def);
                    }
                } else {
                    prop.put("default", def);
                }
            } else {
                required.add(p.getName());
            }
        }
        if (!required.isEmpty()) schema.set("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    static ObjectNode payloadSchemaOf(McpEventCondition c) {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("rowCount").put("type", "integer").put("description",
                c.getNotifyOn() == McpEventCondition.Notify.NEW_ROWS
                        ? "Rows not seen in an earlier check" : "Rows the condition returned");
        props.putObject("countTruncated").put("type", "boolean")
                .put("description", "The check stopped reading at its row limit, so rowCount is a lower bound");
        ObjectNode rules = props.putObject("accessRules");
        rules.put("type", "array");
        rules.put("description", "Access Rules that shaped the check's SQL for the subscriber; absent when none did");
        ObjectNode rule = rules.putObject("items");
        rule.put("type", "object");
        ObjectNode ruleProps = rule.putObject("properties");
        ruleProps.putObject("table").put("type", "string");
        ruleProps.putObject("type").put("type", "string");
        ruleProps.putObject("description").put("type", "string");
        ObjectNode notices = props.putObject("notices");
        notices.put("type", "object");
        ObjectNode access = notices.putObject("properties").putObject("access");
        access.put("type", "array");
        access.put("description", "Show these sentences with the occurrence: rowCount and rows are counted within the"
                + " subscriber's view permissions, so few or no rows can mean no permission rather than no data;"
                + " absent when no Access Rule applied");
        access.putObject("items").put("type", "string");
        ArrayNode required = schema.putArray("required");
        required.add("rowCount");
        if (c.getPayload() == McpEventCondition.Payload.ROWS) {
            props.putObject("columns").put("type", "array").putObject("items").put("type", "string");
            ObjectNode rows = props.putObject("rows");
            rows.put("type", "array");
            rows.put("maxItems", MAX_PAYLOAD_ROWS);
            rows.put("description", "Rows in column order, masked for the subscriber");
            rows.putObject("items").put("type", "array");
            props.putObject("rowsTruncated").put("type", "boolean")
                    .put("description", "More rows matched than rows carries");
            required.add("columns");
            required.add("rows");
        }
        return schema;
    }
}
