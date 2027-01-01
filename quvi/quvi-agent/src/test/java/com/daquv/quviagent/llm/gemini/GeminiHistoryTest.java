package com.daquv.quviagent.llm.gemini;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;

/**
 * Purpose: refactor-safety — 이전 turn 의 model 메시지가 되돌아갈 때의 조각 구성(사고 → 글 → 함수 호출, 호출 id 의 wire 규칙)과 역할 판정이
 * SDK 와 HTTP 두 경로에 같다. HTTP 경로가 {@code model} 역할의 저장 대화를 빈 content 로 보내던 어긋남이 다시 생기지 않는다.
 */
class GeminiHistoryTest {

    private static ToolCall call(String id, String name) {
        return ToolCall.builder().id(id).name(name).arguments(Map.of("q", "x")).build();
    }

    @Test
    void aModelTurnIsMadeOfThoughtThenTextThenCalls() {
        LlmMessage msg = LlmMessage.assistantWithThinking(List.of(call("call-1", "AskData")), "답", "생각", "c2ln");

        List<GeminiHistory.ModelPart> parts = GeminiHistory.modelParts(msg);

        assertThat(parts).hasSize(3);
        assertThat(parts.get(0)).isEqualTo(new GeminiHistory.Thought("생각", "c2ln"));
        assertThat(parts.get(1)).isEqualTo(new GeminiHistory.Text("답"));
        assertThat(parts.get(2)).isInstanceOfSatisfying(GeminiHistory.Call.class,
                c -> assertThat(c.wireId()).isEqualTo("call-1"));
    }

    @Test
    void aCallWhoseIdIsItsNameCarriesNoWireId() {
        List<GeminiHistory.ModelPart> parts = GeminiHistory.modelParts(
                LlmMessage.assistantWithToolCalls(List.of(call("AskData", "AskData"))));

        assertThat(parts).singleElement().isInstanceOfSatisfying(GeminiHistory.Call.class,
                c -> assertThat(c.wireId()).isNull());
    }

    @Test
    void aTurnWithNothingToSendHasNoParts() {
        assertThat(GeminiHistory.modelParts(LlmMessage.assistant(""))).isEmpty();
    }

    @Test
    void assistantAndModelRolesAreBothModelTurns() {
        assertThat(GeminiHistory.isModelTurn(LlmMessage.assistant("a"))).isTrue();
        assertThat(GeminiHistory.isModelTurn(LlmMessage.builder().role("model").content("a").build())).isTrue();
        assertThat(GeminiHistory.isModelTurn(LlmMessage.user("a"))).isFalse();
    }

    @Test
    void theHttpPathSendsAStoredModelRoleTurnAsAModelContent() {
        LlmRequest request = LlmRequest.builder().messages(List.of(
                LlmMessage.user("질문"), LlmMessage.builder().role("model").content("이전 답").build())).build();

        Map<String, Object> body = new GeminiRequestBuilder().buildStructuredRequest(
                LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
                        .modelName("gemini-2.5-flash").modelType("gemini").temperature(0.1).maxTokens(1024).build(),
                request);

        List<Map<String, Object>> contents = listAt(body, "contents");
        assertThat(contents).hasSize(2);
        assertThat(contents.get(1)).containsEntry("role", "model");
        assertThat(listAt(contents.get(1), "parts")).singleElement().satisfies(p -> assertThat(p).containsEntry("text", "이전 답"));
    }
}
