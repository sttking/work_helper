package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-09 콘솔 대화 화면에서 성공한 GetTableSchema 호출이 빨간 점(실패)으로 떴다.
 *          tool loop 가 성공을 응답 속 {@code "success":true} 글자로 찾아, 봉투 없이 돌려주는
 *          핸들러(스키마 JSON·평문)가 전부 실패로 보고됐다. 실패는 이 클래스가 만든 실패 봉투일 때만이다.
 */
class ToolResponseIsErrorTest {

    @Test
    void errorEnvelopeIsError() {
        assertThat(ToolResponse.isError(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "x"))).isTrue();
        assertThat(ToolResponse.isError(ToolResponse.batch(false, Map.of(), List.of()))).isTrue();
        assertThat(ToolResponse.isError(ToolResponse.errorWithVerbatim(
                ToolResponse.INVALID_ARGUMENT, "x", "{\"success\":true}"))).isTrue();
    }

    @Test
    void successEnvelopeIsNotError() {
        assertThat(ToolResponse.isError(ToolResponse.success(Map.of("k", "v")))).isFalse();
        assertThat(ToolResponse.isError(ToolResponse.batch(true, Map.of(), List.of()))).isFalse();
    }

    @Test
    void bareResponsesWithoutEnvelopeAreNotError() {
        // GetTableSchema: 스키마 JSON 그대로
        assertThat(ToolResponse.isError("{\"tables\":[{\"name\":\"CUSTOMER_BASE_MONTHLY\"}]}")).isFalse();
        // Skill·report Read: 평문
        assertThat(ToolResponse.isError("Skill already loaded: foo")).isFalse();
        // 본문 안에 실패 봉투 글자가 우연히 들어 있어도 머리글이 아니면 성공
        assertThat(ToolResponse.isError("[a.txt lines 1-2 of 2]\n{\"success\":false}")).isFalse();
        assertThat(ToolResponse.isError(null)).isFalse();
    }
}
