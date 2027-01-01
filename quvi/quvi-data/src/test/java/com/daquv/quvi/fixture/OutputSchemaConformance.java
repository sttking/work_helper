package com.daquv.quvi.fixture;

import com.daquv.quvi.service.mcp.server.McpBotToolResults;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 도구의 실제 결과가 seed manifest 가 그 도구에 밝힌 MCP {@code outputSchema} 에 맞는가 — 운영자 표면은 이 결과를 그대로
 * {@code structuredContent} 로 싣는다. 핸들러 시험이 성공 결과마다 부른다.
 */
public final class OutputSchemaConformance {

    private static final JsonSchemaFactory FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    private static final McpBotToolResults PUBLISHED = new McpBotToolResults();

    private OutputSchemaConformance() {
    }

    /** {@code tools/list} 가 그 도구에 싣는 outputSchema — 사람에게 묻는 도구면 카드와 정한 뒤의 결과까지 든 것이다. */
    public static JsonSchema schemaOf(String tool) {
        JsonNode published = PUBLISHED.outputSchema(tool);
        assertThat(published).as("outputSchema of %s", tool).isNotNull();
        return FACTORY.getSchema(published);
    }

    /**
     * 성공 결과면 {@link #assertConforms} 로 재고 그대로 돌려준다 — 핸들러 시험의 호출을 감싼다. 실패 봉투와 outputSchema 를 밝히지
     * 않은 도구(글만 내는 Skill)는 재지 않는다.
     */
    public static String whenSuccess(String tool, String handlerResult) {
        if (handlerResult != null && !ToolResponse.isError(handlerResult) && PUBLISHED.outputSchema(tool) != null) {
            assertConforms(tool, handlerResult);
        }
        return handlerResult;
    }

    public static void assertConforms(String tool, String handlerResult) {
        JsonNode result;
        try {
            result = JsonMappers.DEFAULT.readTree(handlerResult);
        } catch (Exception e) {
            throw new AssertionError(tool + " result is not JSON: " + handlerResult, e);
        }
        assertThat(result.isObject()).as("%s result is a JSON object", tool).isTrue();
        assertNodeConforms(tool, result);
    }

    /**
     * 운영자 표면의 {@code tools/call} 결과(CallToolResult)라면 — 구조화된 결과를 켠 배포가 싣는 {@code structuredContent} 가 그
     * 도구의 outputSchema 에 맞는가. 실패·아직 묻는 중인 결과·outputSchema 를 밝히지 않은 도구는 재지 않는다. 결과를 그대로 돌려준다.
     */
    public static JsonNode whenCallSucceeds(String tool, JsonNode callResult) {
        if (callResult == null || !callResult.path("content").isArray() || callResult.path("isError").asBoolean(false)
                || PUBLISHED.outputSchema(tool) == null) {
            return callResult;
        }
        JsonNode structured = PUBLISHED.attach(tool, callResult).get("structuredContent");
        assertThat(structured).as("%s result %s carries structuredContent", tool, callResult).isNotNull();
        assertNodeConforms(tool, structured);
        return callResult;
    }

    public static void assertNodeConforms(String tool, JsonNode result) {
        Set<ValidationMessage> problems = schemaOf(tool).validate(result);
        assertThat(problems).as("%s result %s against its outputSchema", tool, result).isEmpty();
    }
}
