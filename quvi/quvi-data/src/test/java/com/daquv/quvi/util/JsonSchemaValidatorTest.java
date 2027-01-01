package com.daquv.quvi.util;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: property — `JsonSchemaValidator.validate` 의 JSON Schema 형식 검증 보증
 *          (Tool.parameters / ResponseFormat.schema 같은 agent tool calling 입력 JSON 의
 *          빌드-time 검증). 잠그는 invariant:
 *            (1) 6개 standard type 모두 수용: string / number / integer / boolean / array / null
 *                (+ object 는 다른 테스트들이 root 로 사용). 새 표준 타입 누락 시 catch.
 *            (2) `type` field 가 array 인 union (`["string","null"]`) 도 허용 — JSON Schema
 *                draft 7 표준. 단 array 안에도 표준 타입만.
 *            (3) typo 감지 + *경로 표시*: root (`Tool.parameters`), nested
 *                (`properties.x`), items (`items`) 어디서 깨졌는지 메시지에 포함.
 *                LLM-generated 또는 admin UI 입력 시 어디를 고쳐야 할지 알려줘야 함.
 *            (4) malformed JSON → `BusinessException("JSON 파싱 실패")` (catch + 변환).
 *                runtime ToolHandler 가 JsonNode 파싱하다 NPE 로 죽지 않도록 빌드-time 차단.
 *            (5) `type` 없는 schema (e.g. `$ref` 만) 도 통과 — 외부 정의 참조는 허용.
 *            (6) null / empty / blank input → noop (caller 가 optional field 로 사용).
 */
class JsonSchemaValidatorTest {


    @Test
    void validate_nullOrBlank_noException() {
        assertThatCode(() -> JsonSchemaValidator.validate(null, "field")).doesNotThrowAnyException();
        assertThatCode(() -> JsonSchemaValidator.validate("", "field")).doesNotThrowAnyException();
        assertThatCode(() -> JsonSchemaValidator.validate("   ", "field")).doesNotThrowAnyException();
    }

    @Test
    void validate_validSimpleSchema_passes() {
        String json = "{\"type\": \"object\", \"properties\": {\"x\": {\"type\": \"string\"}}}";
        assertThatCode(() -> JsonSchemaValidator.validate(json, "field")).doesNotThrowAnyException();
    }

    @Test
    void validate_validAllStandardTypes_passes() {
        String json = "{\"type\": \"object\", \"properties\": {" +
                "\"a\": {\"type\": \"string\"}," +
                "\"b\": {\"type\": \"number\"}," +
                "\"c\": {\"type\": \"integer\"}," +
                "\"d\": {\"type\": \"boolean\"}," +
                "\"e\": {\"type\": \"array\", \"items\": {\"type\": \"string\"}}," +
                "\"f\": {\"type\": \"null\"}" +
                "}}";
        assertThatCode(() -> JsonSchemaValidator.validate(json, "field")).doesNotThrowAnyException();
    }

    @Test
    void validate_typeTypo_throws() {
        // objecttest 같은 오타
        String json = "{\"type\": \"objecttest\", \"properties\": {}}";
        assertThatThrownBy(() -> JsonSchemaValidator.validate(json, "Tool.parameters"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("invalid JSON Schema type")
                .hasMessageContaining("objecttest")
                .hasMessageContaining("Tool.parameters");
    }

    @Test
    void validate_typeTypoNested_throws() {
        // nested properties 안에 오타
        String json = "{\"type\": \"object\", \"properties\": {\"x\": {\"type\": \"stringg\"}}}";
        assertThatThrownBy(() -> JsonSchemaValidator.validate(json, "Tool.parameters"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("stringg")
                .hasMessageContaining("properties.x");
    }

    @Test
    void validate_typeTypoInItems_throws() {
        String json = "{\"type\": \"array\", \"items\": {\"type\": \"stringg\"}}";
        assertThatThrownBy(() -> JsonSchemaValidator.validate(json, "field"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("stringg")
                .hasMessageContaining("items");
    }

    @Test
    void validate_malformedJson_throws() {
        String json = "{\"type\": \"object\", ";
        assertThatThrownBy(() -> JsonSchemaValidator.validate(json, "Tool.parameters"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("JSON 파싱 실패");
    }

    @Test
    void validate_typeAsArray_validTypes_passes() {
        // JSON Schema는 type을 배열로 지정 가능 (e.g. ["string", "null"])
        String json = "{\"type\": [\"string\", \"null\"]}";
        assertThatCode(() -> JsonSchemaValidator.validate(json, "field")).doesNotThrowAnyException();
    }

    @Test
    void validate_typeAsArray_invalidTypes_throws() {
        String json = "{\"type\": [\"string\", \"foo\"]}";
        assertThatThrownBy(() -> JsonSchemaValidator.validate(json, "field"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("foo");
    }

    @Test
    void validate_noType_passes() {
        // type 필드 없어도 유효 (references, etc.)
        String json = "{\"$ref\": \"#/definitions/Foo\"}";
        assertThatCode(() -> JsonSchemaValidator.validate(json, "field")).doesNotThrowAnyException();
    }
}
