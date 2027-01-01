package com.daquv.quviagent.llm.gemini;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;
import static com.daquv.quviagent.fixture.JsonMaps.mapAt;

/**
 * Purpose: boundary — Gemini API 요청 wire 포맷
 *
 * Rule: LLM-I23, LLM-I29
 */
public class GeminiRequestBuilderTest {

    private static final byte[] PNG_BYTES = {(byte) 0x89, 0x50, 0x4E, 0x47};
    private static final byte[] WEBP_BYTES = {0x52, 0x49, 0x46, 0x46};

    private final GeminiRequestBuilder builder = new GeminiRequestBuilder();

    private LlmConfig config() {
        return LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
                .modelName("gemini-2.5-flash").modelType("gemini").temperature(0.1).maxTokens(1024).build();
    }

    /**
     * incident 2026-09-03 (dev): 보고서 생성이 매번 400 으로 죽었다. Gemini 가
     * MALFORMED_FUNCTION_CALL 을 <b>parts 없는 content</b> 로 돌려주고, 그 빈 assistant 턴이
     * 대화 히스토리에 남아 다음 호출이 "must include at least one parts field" 로 거부됐다 —
     * 재시도가 구조적으로 성공할 수 없는 상태였다.
     */
    @Test
    public void emptyAssistantTurnIsDroppedInsteadOfEmittingContentWithNoParts() {
        LlmRequest request = LlmRequest.builder()
                .messages(List.of(LlmMessage.user("hello"), LlmMessage.assistant("")))
                .build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> contents = listAt(body, "contents");
        assertThat(contents).hasSize(1);
        assertThat(contents.get(0).get("role")).isEqualTo("user");
    }

    @Test
    public void textOnlyEmitsSingleTextPart() {
        LlmRequest request = LlmRequest.ofUser("hello");

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> contents = listAt(body, "contents");
        assertThat(contents).hasSize(1);
        // role-strict Gemini 엔드포인트는 role 없는 content 를 400 으로 거부한다
        assertThat(contents.get(0).get("role")).isEqualTo("user");
        List<Map<String, Object>> parts = listAt(contents.get(0), "parts");
        assertThat(parts).hasSize(1);
        assertThat(parts.get(0).get("text")).isEqualTo("hello");
        assertThat(parts.get(0)).doesNotContainKey("inlineData");
    }

    @Test
    public void multimodalEmitsInlineDataWithBase64() {
        LlmMessage msg = LlmMessage.userMultimodal(List.<LlmContent>of(
                TextPart.of("look at this"),
                ImagePart.ofBytes("image/png", PNG_BYTES)));
        LlmRequest request = LlmRequest.builder().messages(List.of(msg)).build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> contents = listAt(body, "contents");
        List<Map<String, Object>> parts = listAt(contents.get(0), "parts");
        assertThat(parts).hasSize(2);
        assertThat(parts.get(0).get("text")).isEqualTo("look at this");

        Map<String, Object> inline = mapAt(parts.get(1), "inlineData");
        assertThat(inline.get("mimeType")).isEqualTo("image/png");
        assertThat(inline.get("data")).isEqualTo(Base64.getEncoder().encodeToString(PNG_BYTES));
    }

    @Test
    public void multipleImagesPreserveOrder() {
        LlmMessage msg = LlmMessage.userMultimodal(List.<LlmContent>of(
                TextPart.of("compare"),
                ImagePart.ofBytes("image/png", PNG_BYTES),
                ImagePart.ofBytes("image/webp", WEBP_BYTES)));
        LlmRequest request = LlmRequest.builder().messages(List.of(msg)).build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> contents = listAt(body, "contents");
        List<Map<String, Object>> parts = listAt(contents.get(0), "parts");
        assertThat(parts).hasSize(3);

        Map<String, Object> firstInline = mapAt(parts.get(1), "inlineData");
        Map<String, Object> secondInline = mapAt(parts.get(2), "inlineData");
        assertThat(firstInline.get("mimeType")).isEqualTo("image/png");
        assertThat(secondInline.get("mimeType")).isEqualTo("image/webp");
        assertThat(secondInline.get("data")).isEqualTo(Base64.getEncoder().encodeToString(WEBP_BYTES));
    }

    private static List<Map<String, Object>> partsOf(Map<String, Object> content) {
        return listAt(content, "parts");
    }

    /**
     * incident — 2026-07-03 Gemini native(HTTP/API_KEY) 병렬 tool-call 400 회귀.
     *
     * <p>한 model 턴이 functionCall N파트를 content 1개에 담는데, 뒤따르는 N개 tool 결과가
     * "functionResponse 1파트짜리 content N개"로 쪼개지면 Gemini native 가
     * "number of function response parts is equal to the number of function call parts"
     * 로 400 을 낸다. N개 tool 결과는 반드시 <b>단일 content 에 functionResponse N파트</b>로
     * 병합되어 앞 functionCall 개수와 맞아야 한다.
     */
    @Test
    public void parallelToolResultsMergeIntoSingleFunctionResponseContent() {
        LlmMessage assistant = LlmMessage.assistantWithToolCalls(List.of(
                ToolCall.builder().id("calendar").name("calendar").arguments(Map.of()).build(),
                ToolCall.builder().id("tasks").name("tasks").arguments(Map.of()).build()));
        LlmRequest request = LlmRequest.builder().messages(List.of(
                LlmMessage.user("내 오늘 업무"),
                assistant,
                LlmMessage.toolResult("calendar", "일정 2건"),
                LlmMessage.toolResult("tasks", "할일 3건")))
                .build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> contents = listAt(body, "contents");
        // user, model(functionCall x2), tool-results(functionResponse x2) → content 3개
        assertThat(contents).hasSize(3);

        // model 턴: functionCall 2파트
        List<Map<String, Object>> modelParts = partsOf(contents.get(1));
        long functionCallCount = modelParts.stream().filter(p -> p.containsKey("functionCall")).count();
        assertThat(functionCallCount).isEqualTo(2);

        // 그 다음 content 는 정확히 1개이고 functionResponse 2파트 (= functionCall 개수와 동일)
        Map<String, Object> toolContent = contents.get(2);
        assertThat(toolContent.get("role")).isEqualTo("user");
        List<Map<String, Object>> toolParts = partsOf(toolContent);
        assertThat(toolParts).hasSize(2);
        assertThat(toolParts).allMatch(p -> p.containsKey("functionResponse"));

        // name/result 매핑 보존
        Map<String, Object> firstResp = mapAt(toolParts.get(0), "functionResponse");
        Map<String, Object> secondResp = mapAt(toolParts.get(1), "functionResponse");
        assertThat(firstResp.get("name")).isEqualTo("calendar");
        assertThat(((Map<String, Object>) firstResp.get("response")).get("result")).isEqualTo("일정 2건");
        assertThat(secondResp.get("name")).isEqualTo("tasks");
        assertThat(((Map<String, Object>) secondResp.get("response")).get("result")).isEqualTo("할일 3건");
    }

    /**
     * incident — 2026-07-03. tool 결과 묶음 뒤에 다시 user 발화가 오는 멀티턴 시퀀스에서
     * functionResponse 병합 content 가 후속 user content 앞에 순서대로 배치되는지(순서 보존).
     */
    @Test
    public void mergedToolResponsesPrecedeFollowingUserContent() {
        LlmMessage assistant = LlmMessage.assistantWithToolCalls(List.of(
                ToolCall.builder().id("calendar").name("calendar").arguments(Map.of()).build(),
                ToolCall.builder().id("tasks").name("tasks").arguments(Map.of()).build()));
        LlmRequest request = LlmRequest.builder().messages(List.of(
                assistant,
                LlmMessage.toolResult("calendar", "일정 2건"),
                LlmMessage.toolResult("tasks", "할일 3건"),
                LlmMessage.user("다음 질문")))
                .build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> contents = listAt(body, "contents");
        // model, tool-results(merged), user → content 3개
        assertThat(contents).hasSize(3);

        // 병합된 tool 응답 content 가 후속 user content 앞
        Map<String, Object> toolContent = contents.get(1);
        assertThat(partsOf(toolContent)).hasSize(2);
        assertThat(partsOf(toolContent)).allMatch(p -> p.containsKey("functionResponse"));

        Map<String, Object> userContent = contents.get(2);
        assertThat(userContent.get("role")).isEqualTo("user");
        assertThat(partsOf(userContent).get(0).get("text")).isEqualTo("다음 질문");
    }

    /**
     * refactor-safety — 단일 tool 결과(N=1)는 병합 로직 도입 후에도 functionResponse 1파트
     * content 1개로 그대로 유지된다(기존 정상 케이스 회귀 방지).
     */
    @Test
    public void singleToolResultStaysSingleFunctionResponsePart() {
        LlmMessage assistant = LlmMessage.assistantWithToolCalls(List.of(
                ToolCall.builder().id("tasks").name("tasks").arguments(Map.of()).build()));
        LlmRequest request = LlmRequest.builder().messages(List.of(
                assistant,
                LlmMessage.toolResult("tasks", "할일 3건")))
                .build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> contents = listAt(body, "contents");
        assertThat(contents).hasSize(2);
        List<Map<String, Object>> toolParts = partsOf(contents.get(1));
        assertThat(toolParts).hasSize(1);
        assertThat(toolParts.get(0)).containsKey("functionResponse");
    }

    /**
     * incident 2026-10-23 (dev, API key 인증): Orchestrator 가 LoadTools 로 도구를 펼친 바로 다음 호출이
     * 매번 400 으로 죽었다. HTTP 경로가 tool schema 를 OpenAPI 부분집합인 {@code parameters} 에 실어,
     * 데이터 도구의 additionalProperties·WriteFile 의 type 배열이 요청 전체를 거부당했다.
     */
    @Test
    public void toolSchemaGoesToParametersJsonSchemaUnchanged() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "additionalProperties", false,
                "properties", Map.of("cell", Map.of("type", List.of("string", "number", "null"))));
        LlmRequest request = LlmRequest.builder()
                .messages(List.of(LlmMessage.user("hello")))
                .tools(List.of(
                        ToolDefinition.builder().name("WriteFile").description("d").parameters(schema).build(),
                        ToolDefinition.builder().name("Bash").description("d").build()))
                .build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> declarations = listAt(listAt(body, "tools").get(0), "functionDeclarations");
        assertThat(declarations.get(0)).doesNotContainKey("parameters");
        assertThat(declarations.get(0).get("parametersJsonSchema")).isEqualTo(schema);
        assertThat(declarations.get(1)).doesNotContainKeys("parameters", "parametersJsonSchema");
    }

    @Test
    public void topPAndTopKGoIntoGenerationConfigOnlyWhenSet() {
        LlmRequest request = LlmRequest.ofUser("hello");

        Map<String, Object> unset = builder.buildStructuredRequest(config(), request);
        Map<String, Object> set = builder.buildStructuredRequest(config().toBuilder().topP(0.95).topK(64).build(), request);

        assertThat(mapAt(unset, "generationConfig")).doesNotContainKeys("topP", "topK");
        assertThat(mapAt(set, "generationConfig")).containsEntry("topP", 0.95).containsEntry("topK", 64);
    }

    /**
     * incident 2026-12 (#11422): a gateway answered 400 to a filled-in maxOutputTokens (19,988,070 against the model's
     * 1,048,576). A model whose output limit is blank sends none; a stated one goes out as stated.
     */
    @Test
    public void aBlankOutputLimitLeavesMaxOutputTokensOutAndAStatedOneGoesOut() {
        LlmConfig blank = config().toBuilder().maxTokens(null).build();

        Map<String, Object> body = builder.buildStructuredRequest(blank, LlmRequest.ofUser("hi"));
        assertThat(mapAt(body, "generationConfig")).doesNotContainKey("maxOutputTokens");

        Map<String, Object> stated = builder.buildStructuredRequest(config(), LlmRequest.ofUser("hi"));
        assertThat(mapAt(stated, "generationConfig")).containsEntry("maxOutputTokens", 1024);
    }
}
