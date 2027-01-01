package com.daquv.quvi.util;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Set;

/**
 * Tool.parameters / ResponseFormat.schema 같은 JSON Schema 문자열을 저장 전에 검증한다.
 *
 * 현재 최소한의 검증:
 *  - 유효한 JSON인지
 *  - "type" 필드 (있다면) 표준 JSON Schema 타입 중 하나인지 ("objecttest" 같은 오타 방지)
 *
 * 더 정교한 전체 schema 유효성 검증은 외부 라이브러리 도입 시 확장.
 */
public final class JsonSchemaValidator {

    private static final ObjectMapper OBJECT_MAPPER = JsonMappers.DEFAULT;

    private static final Set<String> VALID_JSON_SCHEMA_TYPES = Set.of(
            "object", "array", "string", "number", "integer", "boolean", "null"
    );

    private JsonSchemaValidator() {}

    /**
     * JSON Schema 유효성 검증. 실패 시 BusinessException(INVALID_INPUT) 발생.
     *
     * @param json 검사할 JSON 문자열 (null/blank는 skip)
     * @param fieldName 에러 메시지용 필드 이름 (예: "Tool.parameters", "ResponseFormat.schema")
     */
    public static void validate(String json, String fieldName) {
        if (json == null || json.isBlank()) return;

        JsonNode root;
        try {
            root = OBJECT_MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    fieldName + " JSON 파싱 실패: " + e.getMessage());
        }

        validateTypes(root, fieldName, "$");
    }

    /**
     * 재귀적으로 "type" 필드 값이 표준 JSON Schema 타입인지 확인.
     */
    private static void validateTypes(JsonNode node, String fieldName, String path) {
        if (node == null || !node.isObject()) return;

        JsonNode typeNode = node.get("type");
        if (typeNode != null) {
            if (typeNode.isTextual()) {
                String type = typeNode.asText();
                if (!VALID_JSON_SCHEMA_TYPES.contains(type)) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            fieldName + " invalid JSON Schema type at " + path + ".type: '" + type +
                                    "'. Valid types: " + VALID_JSON_SCHEMA_TYPES);
                }
            } else if (typeNode.isArray()) {
                for (JsonNode t : typeNode) {
                    if (t.isTextual() && !VALID_JSON_SCHEMA_TYPES.contains(t.asText())) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                fieldName + " invalid JSON Schema type at " + path + ".type: '" + t.asText() +
                                        "'. Valid types: " + VALID_JSON_SCHEMA_TYPES);
                    }
                }
            }
        }

        // properties 하위 재귀
        JsonNode properties = node.get("properties");
        if (properties != null && properties.isObject()) {
            properties.fields().forEachRemaining(e ->
                    validateTypes(e.getValue(), fieldName, path + ".properties." + e.getKey()));
        }

        // items 하위 재귀 (array)
        JsonNode items = node.get("items");
        if (items != null) {
            if (items.isObject()) {
                validateTypes(items, fieldName, path + ".items");
            } else if (items.isArray()) {
                int i = 0;
                for (JsonNode item : items) {
                    validateTypes(item, fieldName, path + ".items[" + i + "]");
                    i++;
                }
            }
        }
    }
}
