package com.daquv.quviagent.llm.claude;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.CarriedPrefix;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ResponseFormatDto;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;
import static com.daquv.quviagent.fixture.JsonMaps.mapAt;

/**
 * Purpose: boundary — Claude Messages API 요청 wire 포맷. 캐시는 요청해야만 되므로 system 끝에 breakpoint 를, 다음 요청이 대화
 * 끝까지 품는 요청(도구 루프, 대화를 보낸 그대로 남기는 단발 호출)에는 대화 끝을 따라가는 자동 breakpoint 를, 앞 turn 교환까지만
 * 품는 요청에는 그 마지막 assistant 메시지에 breakpoint 를 단다.
 *
 * 세대마다 받는 칸이 달라, 지금 세대에는 400 이 나는 칸(budget_tokens·temperature·강제 tool_choice)을 싣지 않는다.
 *
 * Rule: LLM-I16, LLM-I17, LLM-I23, LLM-C8, LLM-I29
 */
@Isolated
public class ClaudeRequestBuilderTest {

    private static final byte[] PNG_BYTES = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00};
    private static final byte[] JPEG_BYTES = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x10};

    private final ClaudeRequestBuilder builder = new ClaudeRequestBuilder();

    private LlmConfig config() {
        return LlmConfig.builder().url("https://api.anthropic.com/v1/messages").modelName("claude-sonnet-4-6")
                .modelType("claude").temperature(0.1).maxTokens(1024).build();
    }

    @Test
    public void textOnlyUserMessageKeepsLegacyStringContent() {
        LlmRequest request = LlmRequest.ofUser("hello world");
        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> messages = listAt(body, "messages");
        assertThat(messages).hasSize(1);
        Map<String, Object> first = messages.get(0);
        assertThat(first.get("role")).isEqualTo("user");
        assertThat(first.get("content"))
                .as("legacy text-only messages must still use string content, not blocks")
                .isEqualTo("hello world");
    }

    @Test
    public void multimodalUserMessageWithSingleImageEmitsBlocks() {
        LlmMessage msg = LlmMessage.userMultimodal(List.<LlmContent>of(
                TextPart.of("describe this picture"),
                ImagePart.ofBytes("image/png", PNG_BYTES)));
        LlmRequest request = LlmRequest.builder()
                .messages(List.of(msg))
                .build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> messages = listAt(body, "messages");
        assertThat(messages).hasSize(1);
        Map<String, Object> first = messages.get(0);
        assertThat(first.get("role")).isEqualTo("user");

        List<Map<String, Object>> blocks = listAt(first, "content");
        assertThat(blocks).hasSize(2);

        Map<String, Object> textBlock = blocks.get(0);
        assertThat(textBlock).containsEntry("type", "text")
                .containsEntry("text", "describe this picture");

        Map<String, Object> imageBlock = blocks.get(1);
        assertThat(imageBlock.get("type")).isEqualTo("image");
        Map<String, Object> source = mapAt(imageBlock, "source");
        assertThat(source.get("type")).isEqualTo("base64");
        assertThat(source.get("media_type")).isEqualTo("image/png");
        assertThat(source.get("data")).isEqualTo(Base64.getEncoder().encodeToString(PNG_BYTES));
    }

    @Test
    public void multimodalUserMessageWithMultipleImagesPreservesOrder() {
        LlmMessage msg = LlmMessage.userMultimodal(List.<LlmContent>of(
                TextPart.of("compare these"),
                ImagePart.ofBytes("image/png", PNG_BYTES),
                ImagePart.ofBytes("image/jpeg", JPEG_BYTES)));
        LlmRequest request = LlmRequest.builder()
                .messages(List.of(msg))
                .build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        List<Map<String, Object>> messages = listAt(body, "messages");
        List<Map<String, Object>> blocks = listAt(messages.get(0), "content");
        assertThat(blocks).hasSize(3);
        assertThat(blocks.get(0).get("type")).isEqualTo("text");
        assertThat(blocks.get(1).get("type")).isEqualTo("image");
        assertThat(blocks.get(2).get("type")).isEqualTo("image");

        Map<String, Object> secondSrc = mapAt(blocks.get(2), "source");
        assertThat(secondSrc.get("media_type")).isEqualTo("image/jpeg");
        assertThat(secondSrc.get("data")).isEqualTo(Base64.getEncoder().encodeToString(JPEG_BYTES));
    }

    @Test
    public void theSystemPromptEndsWithACacheBreakpoint() {
        Map<String, Object> body = builder.buildStructuredRequest(config(), LlmRequest.of("규칙", "질문"));

        List<Map<String, Object>> system = listAt(body, "system");
        assertThat(system).hasSize(1);
        assertThat(system.get(0)).containsEntry("type", "text").containsEntry("text", "규칙")
                .containsEntry("cache_control", Map.of("type", "ephemeral"));
    }

    @Test
    public void aToolLoopRequestCarriesTheAutomaticBreakpoint_aOneShotCallDoesNot() {
        LlmRequest withTools = LlmRequest.of("규칙", "질문");
        withTools.setTools(List.of(ToolDefinition.builder().name("AskData").description("d")
                .parameters(Map.of("type", "object")).build()));

        assertThat(builder.buildStructuredRequest(config(), withTools))
                .containsEntry("cache_control", Map.of("type", "ephemeral"));
        assertThat(builder.buildStructuredRequest(config(), LlmRequest.of("규칙", "질문")))
                .doesNotContainKey("cache_control");
    }

    @Test
    public void aOneShotCallTheNextTurnCarriesWholeGetsTheAutomaticBreakpointWithoutTools() {
        LlmRequest carried = LlmRequest.of(null, "표 목록과 질문");
        carried.setCarriedPrefix(CarriedPrefix.WHOLE);

        Map<String, Object> body = builder.buildStructuredRequest(config(), carried);

        assertThat(body).containsEntry("cache_control", Map.of("type", "ephemeral")).doesNotContainKey("tools");
    }

    @Test
    public void carryingOnlyTheEarlierTurnsMarksTheLastAssistantMessage_notTheEnd() {
        LlmRequest request = LlmRequest.builder().systemPrompt("규칙").messages(List.of(
                LlmMessage.user("앞 질문 1"), LlmMessage.assistant("앞 라벨 1"),
                LlmMessage.user("앞 질문 2"), LlmMessage.assistant("앞 라벨 2"),
                LlmMessage.user("이번 질문"))).carriedPrefix(CarriedPrefix.EARLIER_TURNS).build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        assertThat(body).doesNotContainKey("cache_control");
        List<Map<String, Object>> messages = listAt(body, "messages");
        assertThat(messages.get(3).get("content")).isEqualTo(List.of(Map.of("type", "text", "text", "앞 라벨 2",
                "cache_control", Map.of("type", "ephemeral"))));
        assertThat(messages.get(1).get("content")).isEqualTo("앞 라벨 1");
        assertThat(messages.get(4).get("content")).isEqualTo("이번 질문");
    }

    @Test
    public void carryingTheEarlierTurnsOfAFirstTurnMarksNothing() {
        LlmRequest request = LlmRequest.of("규칙", "이번 질문");
        request.setCarriedPrefix(CarriedPrefix.EARLIER_TURNS);

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        assertThat(body).doesNotContainKey("cache_control");
        assertThat(listAt(body, "messages").get(0).get("content")).isEqualTo("이번 질문");
    }

    private LlmConfig config(String model, int thinkingBudget) {
        return LlmConfig.builder().url("https://api.anthropic.com/v1/messages").modelName(model)
                .modelType("claude").temperature(0.1).maxTokens(4096).thinkingBudget(thinkingBudget).build();
    }

    private static LlmRequest forcedToolCall() {
        LlmRequest r = LlmRequest.of("규칙", "질문");
        r.setTools(List.of(ToolDefinition.builder().name("AskData").description("d")
                .parameters(Map.of("type", "object")).build()));
        r.setToolChoice(new ToolChoice.Required());
        return r;
    }

    @Test
    public void currentModelsGetNeitherTemperatureNorBudgetTokens_aThinkingBudgetTurnsOnAdaptive() {
        for (String model : List.of("claude-opus-5-5", "claude-sonnet-5-5", "claude-fable-5-1", "claude-opus-4-8",
                "claude-sonnet-5", "anthropic.claude-opus-5-5")) {
            Map<String, Object> plain = builder.buildStructuredRequest(config(model, 0), LlmRequest.of("s", "q"));
            Map<String, Object> budget = builder.buildStructuredRequest(config(model, 2048), LlmRequest.of("s", "q"));

            assertThat(plain).as(model).doesNotContainKey("temperature").doesNotContainKey("thinking");
            assertThat(budget).as(model).doesNotContainKey("temperature");
            assertThat(mapAt(budget, "thinking")).as(model).containsEntry("type", "adaptive")
                    .doesNotContainKey("budget_tokens");
        }
    }

    @Test
    public void olderModelsKeepTheirRequestShape() {
        Map<String, Object> plain = builder.buildStructuredRequest(config("claude-sonnet-4-6", 0), LlmRequest.of("s", "q"));
        Map<String, Object> budget = builder.buildStructuredRequest(config("claude-sonnet-4-20250514", 2048),
                LlmRequest.of("s", "q"));

        assertThat(plain).containsEntry("temperature", 0.1);
        assertThat(mapAt(budget, "thinking")).containsEntry("type", "enabled").containsEntry("budget_tokens", 2048);
    }

    @Test
    public void anIdWithoutAReadableVersionKeepsTheOlderShape_exceptFableAndMythos() {
        for (String model : List.of("claude-opus", "claude-sonnet", "claude-opus-latest", "claude-sonnet-latest")) {
            Map<String, Object> plain = builder.buildStructuredRequest(config(model, 0), LlmRequest.of("s", "q"));
            Map<String, Object> budget = builder.buildStructuredRequest(config(model, 2048), LlmRequest.of("s", "q"));

            assertThat(plain).as(model).containsEntry("temperature", 0.1);
            assertThat(mapAt(budget, "thinking")).as(model).containsEntry("type", "enabled")
                    .containsEntry("budget_tokens", 2048);
            assertThat(mapAt(builder.buildStructuredRequest(config(model, 0), forcedToolCall()), "tool_choice"))
                    .as(model).containsEntry("type", "any");
        }
        for (String model : List.of("claude-fable", "claude-mythos")) {
            assertThat(builder.buildStructuredRequest(config(model, 0), LlmRequest.of("s", "q")))
                    .as(model).doesNotContainKey("temperature");
        }
    }

    @Test
    public void aForcedToolChoiceGoesAsAutoWhenTheCallThinks_andStaysForcedWhenItDoesNot() {
        assertThat(mapAt(builder.buildStructuredRequest(config("claude-opus-5-5", 0), forcedToolCall()), "tool_choice"))
                .containsEntry("type", "auto");
        assertThat(mapAt(builder.buildStructuredRequest(config("claude-opus-4-8", 2048), forcedToolCall()), "tool_choice"))
                .as("thinking 을 켠 호출").containsEntry("type", "auto");
        assertThat(mapAt(builder.buildStructuredRequest(config("claude-opus-4-8", 0), forcedToolCall()), "tool_choice"))
                .as("Opus 4.8 은 thinking 을 싣지 않으면 생각하지 않는다").containsEntry("type", "any");
        assertThat(mapAt(builder.buildStructuredRequest(config("claude-sonnet-4-6", 0), forcedToolCall()), "tool_choice"))
                .containsEntry("type", "any");
    }

    @Test
    public void outputConfigCarriesEffortOnlyForAdaptiveThinking_besideTheResponseFormat() {
        LlmRequest structured = LlmRequest.of("s", "q");
        structured.setResponseFormat(ResponseFormatDto.builder().name("r").schema(Map.of("type", "object")).build());
        LlmConfig adaptive = LlmConfig.builder().url("https://api.anthropic.com/v1/messages")
                .modelName("claude-opus-5-5").modelType("claude").maxTokens(4096).effortLevel("low").build();
        LlmConfig manual = LlmConfig.builder().url("https://api.anthropic.com/v1/messages")
                .modelName("claude-sonnet-4-6").modelType("claude").maxTokens(4096).thinkingBudget(2048)
                .effortLevel("low").build();

        assertThat(mapAt(builder.buildStructuredRequest(adaptive, structured), "output_config"))
                .containsEntry("effort", "low")
                .containsEntry("format", Map.of("type", "json_schema", "schema", Map.of("type", "object")));
        assertThat(mapAt(builder.buildStructuredRequest(manual, structured), "output_config"))
                .doesNotContainKey("effort").containsKey("format");
        assertThat(builder.buildStructuredRequest(manual, LlmRequest.of("s", "q"))).doesNotContainKey("output_config");
    }

    @Test
    public void parallelToolCallsOffAloneGoesAsAutoWithParallelUseDisabled() {
        LlmRequest r = LlmRequest.of("규칙", "질문");
        r.setTools(List.of(ToolDefinition.builder().name("AskData").description("d")
                .parameters(Map.of("type", "object")).build()));
        r.setParallelToolCalls(false);

        assertThat(mapAt(builder.buildStructuredRequest(config("claude-sonnet-4-6", 0), r), "tool_choice"))
                .containsEntry("type", "auto").containsEntry("disable_parallel_tool_use", true);
    }

    private static LlmMessage thinkingToolTurn(String callId) {
        return LlmMessage.assistantWithThinking(
                List.of(ToolCall.builder().id(callId).name("AskData").arguments(Map.of("q", "x")).build()),
                "찾아보겠습니다", "사고 내용", "sig-" + callId);
    }

    @Test
    public void aToolLoopSendsTheThinkingBlockFirst_andOnlyForTheLoopBeingRun() {
        LlmRequest request = LlmRequest.builder().messages(List.of(
                LlmMessage.user("첫 질문"),
                thinkingToolTurn("t1"),
                LlmMessage.toolResult("t1", "r1"),
                LlmMessage.assistant("첫 답"),
                LlmMessage.user("둘째 질문"),
                thinkingToolTurn("t2"),
                LlmMessage.toolResult("t2", "r2"))).build();

        List<Map<String, Object>> messages = listAt(
                builder.buildStructuredRequest(config("claude-opus-5-5", 0), request), "messages");

        assertThat(listAt(messages.get(1), "content")).as("앞선 turn 의 assistant")
                .extracting(b -> b.get("type")).containsExactly("text", "tool_use");
        List<Map<String, Object>> current = listAt(messages.get(5), "content");
        assertThat(current).extracting(b -> b.get("type")).containsExactly("thinking", "text", "tool_use");
        assertThat(current.get(0)).containsEntry("thinking", "사고 내용").containsEntry("signature", "sig-t2");
    }

    @Test
    public void anAssistantToolTurnWithoutASignatureSendsNoThinkingBlock() {
        LlmMessage unsigned = LlmMessage.assistantWithThinking(
                List.of(ToolCall.builder().id("t1").name("AskData").arguments(Map.of()).build()), null, "사고", null);
        LlmRequest request = LlmRequest.builder().messages(List.of(
                LlmMessage.user("질문"), unsigned, LlmMessage.toolResult("t1", "r"))).build();

        List<Map<String, Object>> messages = listAt(
                builder.buildStructuredRequest(config("claude-opus-5-5", 0), request), "messages");

        assertThat(listAt(messages.get(1), "content")).extracting(b -> b.get("type")).containsExactly("tool_use");
    }

    @Test
    public void aThinkingRequestLeavesNothingInTheInfoLog() {
        Logger logger = (Logger) LoggerFactory.getLogger(ClaudeRequestBuilder.class);
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            builder.buildStructuredRequest(config("claude-opus-5-5", 2048), LlmRequest.of("s", "q"));
            builder.buildStructuredRequest(config("claude-sonnet-4-20250514", 2048), LlmRequest.of("s", "q"));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }

        assertThat(appender.list).as("요청마다 도는 자리의 설정 줄은 INFO 에 쌓이지 않는다")
                .noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.INFO));
    }

    @Test
    public void topPAndTopKNeverGoOut() {
        LlmConfig cfg = config().toBuilder().topP(0.8).topK(20).build();

        assertThat(builder.buildStructuredRequest(cfg, LlmRequest.ofUser("hello"))).doesNotContainKeys("top_p", "top_k");
    }

    /** Claude's request needs max_tokens, so a blank limit is filled with the product's required value and still builds. */
    @Test
    public void aBlankOutputLimitStillBuildsWithTheRequiredOne() {
        LlmConfig blank = config().toBuilder().maxTokens(null).build();

        Map<String, Object> body = builder.buildStructuredRequest(blank, LlmRequest.ofUser("hi"));

        assertThat(body).containsEntry("max_tokens", 32_768);
    }
}
