package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.GeminiResponseDto;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentResponse;

/**
 * Purpose: invariant — 함수 호출 없이 글로 끝난 gemini 응답도 받은 content(생각 조각과 서명, 글)를 그 model 턴에 남겨, 다음
 * 요청이 그 턴 자리에 받은 그대로 되돌린다. HTTP·SDK 경로, stream·비stream 어느 쪽이든 같다. parts 가 빈 content 는
 * 되돌리면 거부되므로 남지 않는다.
 *
 * Rule: LLM-C11
 */
class GeminiTextTurnContentEchoTest {

    private static final String TEXT_ANSWER = """
            {"candidates":[{"content":{"role":"model","parts":[
            {"text":"생각","thought":true,"thoughtSignature":"c2ln"},
            {"text":" 답 ","thoughtSignature":"dHh0"}
            ]},"finishReason":"STOP"}]}
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GeminiResponseParser parser = new GeminiResponseParser(objectMapper);

    @SuppressWarnings("unchecked")
    private Map<String, Object> receivedContent(String body) throws Exception {
        Map<String, Object> root = objectMapper.readValue(body, Map.class);
        return (Map<String, Object>) ((List<Map<String, Object>>) root.get("candidates")).get(0).get("content");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> modelTurnSent(LlmResponse response) {
        LlmMessage turn = LlmMessage.assistant(response.getContent());
        turn.setRawProviderContent(response.getRawProviderContent());
        LlmConfig config = LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
                .modelName("gemini-x").modelType("gemini").maxTokens(1024).build();
        List<Map<String, Object>> contents = (List<Map<String, Object>>) new GeminiRequestBuilder()
                .buildStructuredRequest(config, LlmRequest.builder()
                        .messages(List.of(LlmMessage.user("Q1"), turn, LlmMessage.user("Q2"))).build())
                .get("contents");
        return contents.get(1);
    }

    @Test
    void theHttpPath_echoesATextTurnAsReceived() throws Exception {
        LlmResponse response = parser.parseStructuredHttp(
                objectMapper.readValue(TEXT_ANSWER, GeminiResponseDto.class), TEXT_ANSWER);

        assertThat(response.hasToolCalls()).isFalse();
        assertThat(modelTurnSent(response)).isEqualTo(receivedContent(TEXT_ANSWER));
    }

    @Test
    void theSdkPath_keepsTheReceivedContentOfATextTurn() {
        GenerateContentResponse sdkResponse = GenerateContentResponse.fromJson(TEXT_ANSWER);

        LlmResponse response = parser.parseSdkResponse(sdkResponse);

        assertThat(response.hasToolCalls()).isFalse();
        assertThat(GeminiSdkDelegate.rawContent(response.getRawProviderContent()).toJson())
                .isEqualTo(sdkResponse.candidates().orElseThrow().get(0).content().orElseThrow().toJson());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theHttpStream_keepsTheThoughtAndTextSignaturesOfATextTurn() {
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, c -> { },
                GeminiStreamAccumulator.RawContentFormat.HTTP_MAP);
        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"생각\",\"thought\":true,\"thoughtSignature\":\"c2ln\"}]}}]}");
        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"답\"}]}}]}");
        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"\",\"thoughtSignature\":\"dHh0\"}]},\"finishReason\":\"STOP\"}]}");

        LlmResponse response = acc.finish();

        assertThat(response.hasToolCalls()).isFalse();
        assertThat((List<Map<String, Object>>) modelTurnSent(response).get("parts")).isEqualTo(List.of(
                Map.of("text", "생각", "thought", true, "thoughtSignature", "c2ln"),
                Map.of("text", "답", "thoughtSignature", "dHh0")));
    }

    @Test
    void theSdkStream_keepsTheContentOfATextTurn() {
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, c -> { },
                GeminiStreamAccumulator.RawContentFormat.SDK_CONTENT);
        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"생각\",\"thought\":true,\"thoughtSignature\":\"c2ln\"},{\"text\":\"답\",\"thoughtSignature\":\"dHh0\"}]},\"finishReason\":\"STOP\"}]}");

        LlmResponse response = acc.finish();

        assertThat(response.getRawProviderContent()).isInstanceOf(Content.class);
        String json = ((Content) response.getRawProviderContent()).toJson();
        assertThat(json).contains("c2ln").contains("dHh0").contains("답");
    }

    @Test
    void aTextTurnWithoutPartsKeepsNoContent() throws Exception {
        String body = """
                {"candidates":[{"content":{"role":"model"},"finishReason":"MAX_TOKENS"}]}
                """;
        LlmResponse http = parser.parseStructuredHttp(objectMapper.readValue(body, GeminiResponseDto.class), body);
        LlmResponse sdk = parser.parseSdkResponse(GenerateContentResponse.fromJson(body));
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, c -> { });
        acc.feedHttpFrame(body);
        LlmResponse stream = acc.finish();

        assertThat(http.getRawProviderContent()).isNull();
        assertThat(sdk.getRawProviderContent()).isNull();
        assertThat(stream.getRawProviderContent()).isNull();
    }
}
