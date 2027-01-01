package com.daquv.quviagent.relay;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/** 미리보기 호출의 답에서 서버가 보이라고 밝힌 칸 — 구조로 낸 답이든 JSON 글로 낸 답이든. */
final class PreviewLines {

    private PreviewLines() {
    }

    /** @return 답에 있는 칸, 밝힌 순서대로. 하나도 없으면 비어 있다 — 서버가 미리보기를 내지 못했다 */
    static Map<String, Object> fieldsOf(McpCallResult.Done answer, List<String> fields) {
        Map<String, Object> structured = pick(answer.structured(), fields);
        return structured.isEmpty() ? pick(json(answer.text()), fields) : structured;
    }

    private static Map<String, Object> pick(JsonNode answer, List<String> fields) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (answer != null && answer.isObject()) {
            for (String field : fields) {
                JsonNode value = answer.get(field);
                if (value != null && !value.isNull()) {
                    out.put(field, value.isTextual() ? value.textValue() : value);
                }
            }
        }
        return out;
    }

    private static JsonNode json(String text) {
        try {
            return text == null ? null : JsonMappers.DEFAULT.readTree(text);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
