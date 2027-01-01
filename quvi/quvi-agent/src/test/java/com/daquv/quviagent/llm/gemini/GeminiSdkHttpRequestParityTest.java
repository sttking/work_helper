package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;

/**
 * Purpose: refactor-safety — Service Account 로 가는 SDK 경로와 API key 로 가는 HTTP 경로는 같은 history 에서 같은 contents 를
 * 만든다(연속 tool 결과는 한 content 로 합치고 id 로 호출과 짝짓는다, 서명 없는·깨진 사고 조각은 글로 낮춘다, 빈 model turn 과
 * user·model 이 아닌 role 은 보내지 않는다). tool_choice 도 같은 functionCallingConfig 가 된다. 한쪽만 고치면 이 비교가 깨진다.
 */
class GeminiSdkHttpRequestParityTest {

    private static final String SIGNATURE = Base64.getEncoder().encodeToString("sig".getBytes());

    private final LlmConfig config = LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
            .modelName("gemini-3-flash").modelType("gemini").temperature(0.1).maxTokens(1024)
            .jsonKeyFile("/keys/sa.json").build();
    private final GeminiRequestBuilder httpBuilder = new GeminiRequestBuilder();
    private final GeminiSdkDelegate sdkDelegate = new GeminiSdkDelegate(config, null, new LlmHttpTransport());

    static List<Named<List<LlmMessage>>> histories() {
        ToolCall a = ToolCall.builder().id("fc-a").name("ExecuteSql").arguments(Map.of("sql", "SELECT 1")).build();
        ToolCall b = ToolCall.builder().id("fc-b").name("ExecuteSql").arguments(Map.of("sql", "SELECT 2")).build();
        // id 를 주지 않는 모델은 이름이 id 자리에 온다 — wire 에는 id 를 싣지 않는다
        ToolCall unnamed = ToolCall.builder().id("SearchDocument").name("SearchDocument")
                .arguments(Map.of("query", "q")).build();
        return List.of(
                Named.of("병렬 호출의 결과를 거꾸로 돌려준 뒤 다음 질문", List.of(
                        LlmMessage.user("q"),
                        LlmMessage.assistantWithToolCalls(List.of(a, b)),
                        LlmMessage.toolResult("fc-b", "r2"),
                        LlmMessage.toolResult("fc-a", "r1"),
                        LlmMessage.user("next"))),
                Named.of("history 가 tool 결과로 끝남", List.of(
                        LlmMessage.user("q"),
                        LlmMessage.assistantWithToolCalls(List.of(unnamed), "looking"),
                        LlmMessage.toolResult("SearchDocument", "r1"))),
                Named.of("서명 있는 사고 조각", List.of(
                        LlmMessage.user("q"),
                        LlmMessage.assistantWithThinking(List.of(a), "text", "thinking", SIGNATURE),
                        LlmMessage.toolResult("fc-a", "r1"))),
                Named.of("서명 없는 사고 조각", List.of(
                        LlmMessage.user("q"),
                        LlmMessage.assistantWithThinking(List.of(a), null, "thinking", null),
                        LlmMessage.toolResult("fc-a", "r1"))),
                Named.of("읽히지 않는 서명", List.of(
                        LlmMessage.user("q"),
                        LlmMessage.assistantWithThinking(List.of(a), null, "thinking", "%%not-base64%%"),
                        LlmMessage.toolResult("fc-a", "r1"))),
                Named.of("내용도 호출도 없는 model turn", List.of(
                        LlmMessage.user("q"),
                        LlmMessage.assistant(""),
                        LlmMessage.user("again"))),
                Named.of("history 안의 system 메시지", List.of(
                        LlmMessage.system("rules"),
                        LlmMessage.user("q"),
                        LlmMessage.assistant("a"),
                        LlmMessage.user("next"))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("histories")
    void bothPathsBuildTheSameContents(List<LlmMessage> history) {
        List<Object> sdk = new ArrayList<>();
        for (Content content : GeminiSdkDelegate.convertMessages(history)) {
            sdk.add(readJson(content.toJson()));
        }
        Object http = readJson(write(httpBuilder.buildStructuredRequest(config,
                LlmRequest.builder().messages(history).build()).get("contents")));

        assertThat(sdk).isEqualTo(http);
    }

    static List<ToolChoice> statedChoices() {
        return List.of(ToolChoice.REQUIRED, ToolChoice.NONE, ToolChoice.specific("ExecuteSql"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("statedChoices")
    void aStatedToolChoiceBecomesTheSameFunctionCallingConfig(ToolChoice choice) {
        LlmRequest request = withTools(choice);

        GenerateContentConfig sdk = sdkDelegate.buildConfig(request);
        Object http = httpBuilder.buildStructuredRequest(config, request).get("toolConfig");

        assertThat(sdk.toolConfig()).isPresent();
        assertThat(readJson(sdk.toolConfig().get().toJson())).isEqualTo(readJson(write(http)));
    }

    @Test
    void autoLeavesTheProviderDefaultOnTheSdkPath() {
        // HTTP 경로는 mode AUTO 를 적고 SDK 경로는 비워 둔다 — 둘 다 Gemini 의 기본값 AUTO 다
        assertThat(sdkDelegate.buildConfig(withTools(ToolChoice.AUTO)).toolConfig()).isEmpty();
        assertThat(sdkDelegate.buildConfig(withTools(null)).toolConfig()).isEmpty();
    }

    private static LlmRequest withTools(ToolChoice choice) {
        return LlmRequest.builder().messages(List.of(LlmMessage.user("q")))
                .tools(List.of(ToolDefinition.builder().name("ExecuteSql").description("run")
                        .parameters(Map.of("type", "object")).build()))
                .toolChoice(choice).build();
    }

    private static Object readJson(String json) {
        try {
            return JsonMappers.DEFAULT.readValue(json, new TypeReference<Object>() { });
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static String write(Object value) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(value);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
