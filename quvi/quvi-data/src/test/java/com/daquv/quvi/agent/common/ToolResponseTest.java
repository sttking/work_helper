package com.daquv.quvi.agent.common;

import com.daquv.quvi.service.tool.ToolResponse;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — `ToolResponse` 의 success/error JSON envelope contract.
 *          tool handler 가 LLM 에 돌려주는 응답의 표준 형식 (`{"success":true,"data":...}` /
 *          `{"success":false,"error":...}`). LLM 이 이 형식을 prompt 에서 학습 — 형식 변경
 *          시 모든 tool 의 LLM 응답 처리가 영향받음.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: MSF-C13
 */
public class ToolResponseTest {

    @Test
    public void testSuccess_WithData_ReturnsSuccessJson() {
        // Given
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("key", "value");

        // When
        String result = ToolResponse.success(data);

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("\"key\":\"value\"");
    }

    @Test
    public void testSuccess_EmptyData_ReturnsSuccessWithEmptyData() {
        // Given
        Map<String, Object> data = new LinkedHashMap<>();

        // When
        String result = ToolResponse.success(data);

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("\"data\":{}");
    }

    @Test
    public void testError_WithCodeAndMessage_ReturnsErrorJson() {
        // Given
        String code = ToolResponse.MISSING_ARGUMENT;
        String message = "Required argument 'name' is missing";

        // When
        String result = ToolResponse.error(code, message);

        // Then
        assertThat(result).contains("\"success\":false");
        assertThat(result).contains("\"code\":\"MISSING_ARGUMENT\"");
        assertThat(result).contains("Required argument 'name' is missing");
    }

    @Test
    public void testError_SqlExecutionError_ReturnsCorrectCode() {
        // When
        String result = ToolResponse.error(ToolResponse.SQL_EXECUTION_ERROR, "syntax error");

        // Then
        assertThat(result).contains("\"code\":\"SQL_EXECUTION_ERROR\"");
        assertThat(result).contains("syntax error");
    }

    @Test
    public void testBatch_OverallSuccess_ReturnsBatchJson() {
        // Given
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", 2);
        summary.put("passed", 2);

        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("index", 0);
        item1.put("status", "success");

        Map<String, Object> item2 = new LinkedHashMap<>();
        item2.put("index", 1);
        item2.put("status", "success");

        // When
        String result = ToolResponse.batch(true, summary, List.of(item1, item2));

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("\"total\":2");
        assertThat(result).contains("\"items\":");
    }

    @Test
    public void testBatch_OverallFailure_ReturnsBatchWithFalse() {
        // Given
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", 2);
        summary.put("failed", 1);

        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("status", "error");

        // When
        String result = ToolResponse.batch(false, summary, List.of(item1));

        // Then
        assertThat(result).contains("\"success\":false");
        assertThat(result).contains("\"failed\":1");
    }

    @Test
    public void testErrorCodes_AllDefined() {
        // Then
        assertThat(ToolResponse.MISSING_ARGUMENT).isEqualTo("MISSING_ARGUMENT");
        assertThat(ToolResponse.INVALID_ARGUMENT).isEqualTo("INVALID_ARGUMENT");
        assertThat(ToolResponse.FILE_NOT_FOUND).isEqualTo("FILE_NOT_FOUND");
        assertThat(ToolResponse.PATH_TRAVERSAL).isEqualTo("PATH_TRAVERSAL");
        assertThat(ToolResponse.FILE_READ_ERROR).isEqualTo("FILE_READ_ERROR");
        assertThat(ToolResponse.FILE_WRITE_ERROR).isEqualTo("FILE_WRITE_ERROR");
        assertThat(ToolResponse.OLD_STRING_NOT_FOUND).isEqualTo("OLD_STRING_NOT_FOUND");
        assertThat(ToolResponse.SQL_EXECUTION_ERROR).isEqualTo("SQL_EXECUTION_ERROR");
        assertThat(ToolResponse.DATA_SURFACE_ERROR).isEqualTo("DATA_SURFACE_ERROR");
        assertThat(ToolResponse.NL2SQL_FAILED).isEqualTo("NL2SQL_FAILED");
        assertThat(ToolResponse.ANALYSIS_FAILED).isEqualTo("ANALYSIS_FAILED");
        assertThat(ToolResponse.NOT_CONFIGURED).isEqualTo("NOT_CONFIGURED");
        assertThat(ToolResponse.TOOL_NOT_AVAILABLE).isEqualTo("TOOL_NOT_AVAILABLE");
        assertThat(ToolResponse.PRECONDITION_NOT_MET).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(ToolResponse.AMBIGUOUS_MATCH).isEqualTo("AMBIGUOUS_MATCH");
        assertThat(ToolResponse.LOW_CONFIDENCE).isEqualTo("LOW_CONFIDENCE");
        assertThat(ToolResponse.RANGE_MISMATCH).isEqualTo("RANGE_MISMATCH");
        assertThat(ToolResponse.INTERNAL_ERROR).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    public void testSuccess_WithNestedData_SerializesCorrectly() {
        // Given
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("inner", "data");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("nested", nested);
        data.put("list", List.of("a", "b"));

        // When
        String result = ToolResponse.success(data);

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("\"inner\":\"data\"");
    }
}
