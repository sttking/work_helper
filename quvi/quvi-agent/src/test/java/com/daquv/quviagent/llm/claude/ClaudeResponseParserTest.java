package com.daquv.quviagent.llm.claude;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.store.StoredMessages;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.ClaudeResponseDto;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;

/**
 * Purpose: boundary — Claude 응답의 thinking 블록 서명은 스트림이 아닌 응답에서도 읽어, 다음 요청이 사고 블록을 되돌릴 수 있게 한다.
 * 여러 text 블록은 streaming 여부와 관계없이 같은 글로 이어 읽히고, 여러 thinking 블록 중에는 한 블록의 글·서명 쌍이 그대로 남는다.
 * provider 가 가린 사고({@code redacted_thinking})의 암호문도 두 경로 모두 받은 순서대로 읽어 되돌린다.
 * 거절(refusal)은 content filter, context window 가 차서 멈춘 답은 length 로 끝난 답이 된다 — 그 외 종료처럼 같은 요청을 되풀이하지 않는다.
 *
 * Rule: LLM-C8
 */
public class ClaudeResponseParserTest {

    private final ClaudeResponseParser parser = new ClaudeResponseParser();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    public void everyTextBlockIsJoinedAsTheStreamedPathJoinsItAndOneThinkingBlockStaysIntact() throws Exception {
        String body = "{\"content\":["
                + "{\"type\":\"thinking\",\"thinking\":\"먼저 \",\"signature\":\"s1\"},"
                + "{\"type\":\"text\",\"text\":\"조회합니다.\"},"
                + "{\"type\":\"thinking\",\"thinking\":\"다음\",\"signature\":\"s2\"},"
                + "{\"type\":\"text\",\"text\":\" 결과입니다.\"},"
                + "{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"AskData\",\"input\":{}}],"
                + "\"stop_reason\":\"tool_use\"}";
        LlmResponse plain = parser.parseStructured(mapper.readValue(body, ClaudeResponseDto.class), body);

        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(mapper, c -> {});
        feedBlock(acc, 0, "thinking", "{\"type\":\"thinking_delta\",\"thinking\":\"먼저 \"}",
                "{\"type\":\"signature_delta\",\"signature\":\"s1\"}");
        feedBlock(acc, 1, "text", "{\"type\":\"text_delta\",\"text\":\"조회합니다.\"}");
        feedBlock(acc, 2, "thinking", "{\"type\":\"thinking_delta\",\"thinking\":\"다음\"}",
                "{\"type\":\"signature_delta\",\"signature\":\"s2\"}");
        feedBlock(acc, 3, "text", "{\"type\":\"text_delta\",\"text\":\" 결과입니다.\"}");
        acc.feed("content_block_start", "{\"type\":\"content_block_start\",\"index\":4,"
                + "\"content_block\":{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"AskData\"}}");
        acc.feed("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}");
        acc.feed("message_stop", "{\"type\":\"message_stop\"}");
        LlmResponse streamed = acc.finish();

        assertThat(plain.getContent()).isEqualTo("조회합니다. 결과입니다.").isEqualTo(streamed.getContent());
        assertThat(plain.getThinking()).isEqualTo("다음");
        assertThat(plain.getThinkingSignature()).isEqualTo("s2");
        assertThat(streamed.getThinking()).isEqualTo("다음");
        assertThat(streamed.getThinkingSignature()).isEqualTo("s2");
        assertThat(plain.getToolCalls()).extracting(ToolCall::getId).containsExactly("t1");
    }

    @Test
    public void thinkingSignatureIsKeptOnToolCallAndTextResponses() throws Exception {
        String toolBody = "{\"content\":[{\"type\":\"thinking\",\"thinking\":\"생각\",\"signature\":\"sig1\"},"
                + "{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"AskData\",\"input\":{}}],\"stop_reason\":\"tool_use\"}";
        String textBody = "{\"content\":[{\"type\":\"thinking\",\"thinking\":\"생각\",\"signature\":\"sig2\"},"
                + "{\"type\":\"text\",\"text\":\"답\"}],\"stop_reason\":\"end_turn\"}";

        LlmResponse tool = parser.parseStructured(mapper.readValue(toolBody, ClaudeResponseDto.class), toolBody);
        LlmResponse text = parser.parseStructured(mapper.readValue(textBody, ClaudeResponseDto.class), textBody);

        assertThat(tool.toAssistantMessage().getThinkingSignature()).isEqualTo("sig1");
        assertThat(text.getThinkingSignature()).isEqualTo("sig2");
    }

    @Test
    public void aSignedThinkingBlockWithEmptyTextIsSentBackAsReceived() throws Exception {
        // thinking 표시를 생략한 응답(Opus 5 이후 기본)은 사고 글이 비고 서명만 온다
        String body = "{\"content\":[{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"sig-omitted\"},"
                + "{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"AskData\",\"input\":{}}],\"stop_reason\":\"tool_use\"}";
        LlmResponse response = parser.parseStructured(mapper.readValue(body, ClaudeResponseDto.class), body);

        LlmRequest next = LlmRequest.builder().messages(List.of(
                LlmMessage.user("질문"), response.toAssistantMessage(), LlmMessage.toolResult("t1", "r"))).build();
        LlmConfig config = LlmConfig.builder().url("https://api.anthropic.com/v1/messages").modelName("claude-opus-5-5")
                .modelType("claude").maxTokens(1024).build();
        List<Map<String, Object>> messages = listAt(new ClaudeRequestBuilder().buildStructuredRequest(config, next), "messages");

        List<Map<String, Object>> assistant = listAt(messages.get(1), "content");
        assertThat(assistant).extracting(b -> b.get("type")).containsExactly("thinking", "tool_use");
        assertThat(assistant.get(0)).containsEntry("thinking", "").containsEntry("signature", "sig-omitted");
    }

    @Test
    public void aRedactedOnlyThinkingToolResponseSendsItsBlocksBackOnEitherPath() throws Exception {
        // provider 가 사고를 가린 응답은 글·서명 없는 redacted_thinking 블록만 온다 — 빠뜨리면 사고 블록 없는 turn 이 나가 400 이다
        String body = "{\"content\":[{\"type\":\"redacted_thinking\",\"data\":\"enc-1\"},"
                + "{\"type\":\"redacted_thinking\",\"data\":\"enc-2\"},"
                + "{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"AskData\",\"input\":{}}],\"stop_reason\":\"tool_use\"}";
        LlmResponse plain = parser.parseStructured(mapper.readValue(body, ClaudeResponseDto.class), body);

        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(mapper, c -> {});
        acc.feed("content_block_start", "{\"type\":\"content_block_start\",\"index\":0,"
                + "\"content_block\":{\"type\":\"redacted_thinking\",\"data\":\"enc-1\"}}");
        acc.feed("content_block_start", "{\"type\":\"content_block_start\",\"index\":1,"
                + "\"content_block\":{\"type\":\"redacted_thinking\",\"data\":\"enc-2\"}}");
        acc.feed("content_block_start", "{\"type\":\"content_block_start\",\"index\":2,"
                + "\"content_block\":{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"AskData\"}}");
        acc.feed("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}");
        acc.feed("message_stop", "{\"type\":\"message_stop\"}");
        LlmResponse streamed = acc.finish();

        // workflow 이어 가기는 저장했다 읽은 대화로 도구 루프를 잇는다
        LlmMessage resumed = StoredMessages.deserialize(StoredMessages.serialize(List.of(plain.toAssistantMessage()))).get(0);
        for (LlmMessage turn : List.of(plain.toAssistantMessage(), streamed.toAssistantMessage(), resumed)) {
            List<Map<String, Object>> assistant = assistantBlocksOfNextRequest(turn);
            assertThat(assistant).extracting(b -> b.get("type"))
                    .containsExactly("redacted_thinking", "redacted_thinking", "tool_use");
            assertThat(assistant).extracting(b -> b.get("data")).containsExactly("enc-1", "enc-2", null);
        }
    }

    private static List<Map<String, Object>> assistantBlocksOfNextRequest(LlmMessage assistantTurn) {
        LlmRequest next = LlmRequest.builder().messages(List.of(
                LlmMessage.user("질문"), assistantTurn, LlmMessage.toolResult("t1", "r"))).build();
        LlmConfig config = LlmConfig.builder().url("https://api.anthropic.com/v1/messages").modelName("claude-opus-5-5")
                .modelType("claude").maxTokens(1024).build();
        List<Map<String, Object>> messages = listAt(new ClaudeRequestBuilder().buildStructuredRequest(config, next), "messages");
        return listAt(messages.get(1), "content");
    }

    @Test
    public void refusalEndsAsContentFilterAndAFullContextWindowAsLength() throws Exception {
        assertThat(finishOf("refusal")).isEqualTo(FinishReason.CONTENT_FILTER);
        assertThat(finishOf("model_context_window_exceeded")).isEqualTo(FinishReason.LENGTH);
        assertThat(finishOf("max_tokens")).isEqualTo(FinishReason.LENGTH);
    }

    private FinishReason finishOf(String stopReason) throws Exception {
        String body = "{\"content\":[{\"type\":\"text\",\"text\":\"답\"}],\"stop_reason\":\"" + stopReason + "\"}";
        LlmResponse response = parser.parseStructured(mapper.readValue(body, ClaudeResponseDto.class), body);
        assertThat(response.getContent()).isEqualTo("답");
        return response.getFinishReason();
    }

    private static void feedBlock(ClaudeStreamAccumulator acc, int index, String type, String... deltas) {
        acc.feed("content_block_start", "{\"type\":\"content_block_start\",\"index\":" + index
                + ",\"content_block\":{\"type\":\"" + type + "\"}}");
        for (String delta : deltas) {
            acc.feed("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":" + index
                    + ",\"delta\":" + delta + "}");
        }
    }
}
