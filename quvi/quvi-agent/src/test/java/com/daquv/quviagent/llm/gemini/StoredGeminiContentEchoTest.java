package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.store.StoredMessages;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.Part;

/**
 * Purpose: invariant — 저장했다 꺼낸 대화의 gemini model 턴은 그 턴이 받은 content(생각 조각과 서명)를 그대로 되돌린다. HTTP
 * 경로는 저장 전과 같은 contents 를 보내고, SDK 경로는 저장 전과 같은 Content 를 다시 세운다. 받은 content 가 없는 턴은 HTTP
 * 경로에서도 사고·글·함수 호출로 다시 세운다.
 * (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: LLM-C11
 */
class StoredGeminiContentEchoTest {

    private static final ToolCall CALL = ToolCall.builder().id("c1").name("AskData")
            .arguments(Map.of("question", "q")).build();

    private static List<LlmMessage> storedAndRead(List<LlmMessage> messages) throws Exception {
        return StoredMessages.deserialize(StoredMessages.serialize(messages));
    }

    private static List<LlmMessage> conversation(Object raw) {
        LlmMessage asked = LlmMessage.assistantWithThinking(List.of(CALL), null, "thinking", "c2ln");
        asked.setRawProviderContent(raw);
        return List.of(LlmMessage.user("Q1"), asked, LlmMessage.toolResult("c1", "rows"), LlmMessage.user("Q2"));
    }

    @Test
    void theHttpPath_sendsTheSameContentsAfterStorage() throws Exception {
        Map<String, Object> raw = Map.of("role", "model", "parts", List.of(
                Map.of("text", "thinking", "thought", true, "thoughtSignature", "c2ln"),
                Map.of("functionCall", Map.of("name", "AskData", "args", Map.of("question", "q")))));
        GeminiRequestBuilder builder = new GeminiRequestBuilder();
        LlmConfig config = LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
                .modelName("gemini-x").modelType("gemini").maxTokens(1024).build();
        List<LlmMessage> live = conversation(raw);

        Object before = builder.buildStructuredRequest(config, LlmRequest.builder().messages(live).build())
                .get("contents");
        Object after = builder.buildStructuredRequest(config,
                LlmRequest.builder().messages(storedAndRead(live)).build()).get("contents");

        assertThat(after).isEqualTo(before);
        assertThat(after.toString()).contains("thoughtSignature");
    }

    @Test
    void theHttpPath_rebuildsATurnWithoutContentFromItsThinkingTextAndCalls() {
        LlmMessage signed = LlmMessage.assistantWithThinking(List.of(CALL), "answer", "thinking", "c2ln");
        LlmMessage unsigned = LlmMessage.assistantWithThinking(null, "answer2", "thinking2", null);
        LlmConfig config = LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
                .modelName("gemini-x").modelType("gemini").maxTokens(1024).build();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> contents = (List<Map<String, Object>>) new GeminiRequestBuilder()
                .buildStructuredRequest(config, LlmRequest.builder().messages(List.of(LlmMessage.user("Q1"), signed,
                        LlmMessage.toolResult("c1", "rows"), unsigned, LlmMessage.user("Q2"))).build())
                .get("contents");

        assertThat(contents.get(1).get("parts")).isEqualTo(List.of(
                Map.of("text", "thinking", "thought", true, "thoughtSignature", "c2ln"),
                Map.of("text", "answer"),
                Map.of("functionCall", Map.of("name", "AskData", "args", Map.of("question", "q"), "id", "c1"))));
        // 서명이 없는 사고 조각은 400 을 피하려고 글 조각으로 간다 — SDK 경로와 같다.
        assertThat(contents.get(3).get("parts")).isEqualTo(List.of(
                Map.of("text", "thinking2"), Map.of("text", "answer2")));
    }

    @Test
    void theSdkPath_rebuildsTheSameContentAfterStorage() throws Exception {
        Content raw = Content.builder().role("model").parts(List.of(
                Part.builder().text("thinking").thought(true)
                        .thoughtSignature("sig".getBytes(StandardCharsets.UTF_8)).build(),
                Part.builder().functionCall(FunctionCall.builder().name("AskData")
                        .args(Map.of("question", "q")).build()).build())).build();

        Object read = storedAndRead(conversation(raw)).get(1).getRawProviderContent();

        // Content 의 equals 는 서명 byte[] 를 참조로 견준다 — 보내는 모양(JSON)으로 견준다.
        assertThat(GeminiSdkDelegate.rawContent(read).toJson()).isEqualTo(raw.toJson());
        assertThat(raw.toJson()).contains("thoughtSignature");
    }
}
