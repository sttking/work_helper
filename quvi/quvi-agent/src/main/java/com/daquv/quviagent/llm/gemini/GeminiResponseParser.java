package com.daquv.quviagent.llm.gemini;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.GeminiResponseDto;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.common.LlmEmptyResponseException;
import com.daquv.quviagent.llm.common.LlmResponseParseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;

import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

@Slf4j
class GeminiResponseParser {

    private final ObjectMapper objectMapper;

    GeminiResponseParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Parse SDK GenerateContentResponse into LlmResponse.
     */
    LlmResponse parseSdkResponse(GenerateContentResponse response) {
        String rawBody = response.toJson();

        // Extract thinking and text from parts
        String thinkingContent = null;
        String textContent = null;
        try {
            Optional<List<Candidate>> candidatesOpt = response.candidates();
            if (candidatesOpt.isPresent() && !candidatesOpt.get().isEmpty()) {
                Content respContent = candidatesOpt.get().get(0).content().orElse(null);
                if (respContent != null) {
                    Optional<List<Part>> partsOpt = respContent.parts();
                    if (partsOpt.isPresent()) {
                        StringBuilder thinkingBuilder = new StringBuilder();
                        StringBuilder textBuilder = new StringBuilder();
                        for (Part part : partsOpt.get()) {
                            if (part.thought().orElse(false) && part.text().isPresent()) {
                                if (thinkingBuilder.length() > 0) thinkingBuilder.append("\n");
                                thinkingBuilder.append(part.text().get());
                            } else if (part.text().isPresent()) {
                                textBuilder.append(part.text().get());
                            }
                        }
                        if (thinkingBuilder.length() > 0) {
                            thinkingContent = thinkingBuilder.toString();
                        }
                        if (textBuilder.length() > 0) {
                            textContent = textBuilder.toString();
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Failed to extract thinking from SDK response: {}", e.getMessage());
        }

        // Function calls
        List<FunctionCall> sdkFunctionCalls = null;
        try {
            sdkFunctionCalls = response.functionCalls();
        } catch (IllegalArgumentException e) {
            log.warn("SDK functionCalls() 실패: {}. raw response length: {}", e.getClass().getSimpleName(), bodyLength(rawBody));
            return parseFunctionCallsFromRawJson(rawBody, textContent, thinkingContent, extractModelContent(response));
        }

        if (sdkFunctionCalls != null && !sdkFunctionCalls.isEmpty()) {
            List<ToolCall> toolCalls = new ArrayList<>();
            for (FunctionCall fc : sdkFunctionCalls) {
                String name = fc.name().orElse("");
                Map<String, Object> args = fc.args().orElse(new HashMap<>());
                toolCalls.add(ToolCall.builder()
                    .id(GeminiCallIds.idOrName(fc.id().orElse(null), name))
                    .name(name)
                    .arguments(args)
                    .build());
            }

            LlmResponse llmResponse = LlmResponse.ofToolCalls(toolCalls, textContent, thinkingContent, rawBody);
            // 원본 Content 보존: thought signature 등 provider 고유 메타데이터를
            // 다음 turn에 그대로 전달하기 위해 model Content 객체를 저장
            llmResponse.setRawProviderContent(extractModelContent(response));
            setSdkUsage(llmResponse, response);
            return llmResponse;
        }

        // Text only
        FinishReason finishReason = FinishReason.STOP;
        try {
            Optional<List<Candidate>> fc = response.candidates();
            if (fc.isPresent() && !fc.get().isEmpty()) {
                String raw = fc.get().get(0).finishReason()
                        .map(Object::toString).orElse(null);
                finishReason = FinishReason.fromGemini(raw);
            }
        } catch (Exception ignored) {
            // keep default STOP
        }
        LlmResponse result = LlmResponse.ofText(
                textContent != null ? textContent.trim() : "",
                thinkingContent,
                rawBody,
                finishReason);
        keepSdkContent(result, extractModelContent(response));
        setSdkUsage(result, response);
        return result;
    }

    /**
     * Parse structured HTTP response with tool calls.
     */
    LlmResponse parseStructuredHttp(GeminiResponseDto responseDto, String rawBody) {
        if (responseDto == null) {
            throw new LlmEmptyResponseException("Gemini API response is empty", "Gemini");
        }

        if (responseDto.hasError()) {
            GeminiResponseDto.Error error = responseDto.getError();
            throw new LlmResponseParseException("Gemini API error: " + error.getMessage(), "Gemini");
        }

        if (!responseDto.isSuccessful()) {
            throw new LlmEmptyResponseException("Gemini API response failed", "Gemini");
        }

        if (responseDto.getCandidates() == null || responseDto.getCandidates().isEmpty()) {
            throw new LlmEmptyResponseException("Gemini response has no candidates", "Gemini");
        }

        GeminiResponseDto.Candidate candidate = responseDto.getCandidates().get(0);
        GeminiResponseDto.Content content = candidate.getContent();

        String textContent = content.getAnswerText();
        StringBuilder thinkingBuilder = new StringBuilder();
        List<ToolCall> toolCalls = new ArrayList<>();

        if (content.getParts() != null) {
            for (GeminiResponseDto.Part part : content.getParts()) {
                if (part.getText() != null && Boolean.TRUE.equals(part.getThought())) {
                    if (thinkingBuilder.length() > 0) thinkingBuilder.append("\n");
                    thinkingBuilder.append(part.getText());
                }
            }
        }
        String thinkingContent = thinkingBuilder.length() > 0 ? thinkingBuilder.toString() : null;

        // Parse raw body for functionCall parts (Gemini specific)
        // contentMap을 rawProviderContent로 보존하여 thought_signature round-trip 지원
        Map<String, Object> rawContentMap = null;
        String thinkingSignature = null;
        try {
            rawContentMap = firstCandidateContent(rawBody);
            List<Map<String, Object>> parts = partsOf(rawContentMap);
            toolCalls.addAll(extractFunctionCalls(parts));
            for (Map<String, Object> part : parts) {
                // thinking part에서 thoughtSignature 추출
                if (Boolean.TRUE.equals(part.get("thought")) && part.containsKey("thoughtSignature")) {
                    thinkingSignature = (String) part.get("thoughtSignature");
                }
            }
        } catch (Exception e) {
            // 예외 메시지는 파서가 본문 조각을 되풀이할 수 있어 클래스 이름과 길이만 남긴다.
            log.warn("Failed to parse Gemini functionCall from raw body: {} (length={})",
                    e.getClass().getSimpleName(), bodyLength(rawBody));
        }

        if (!toolCalls.isEmpty()) {
            LlmResponse llmResponse = LlmResponse.ofToolCalls(toolCalls, textContent, thinkingContent, thinkingSignature, rawBody);
            // 원본 content Map 보존: thought signature 등 provider 고유 메타데이터를
            // 다음 turn에 그대로 전달하기 위해 rawContentMap을 저장
            if (rawContentMap != null) {
                llmResponse.setRawProviderContent(rawContentMap);
            }
            setHttpUsage(llmResponse, responseDto);
            return llmResponse;
        }

        FinishReason finishReason = FinishReason.fromGemini(candidate.getFinishReason());
        LlmResponse result = LlmResponse.ofText(
                textContent != null ? textContent.trim() : "",
                thinkingContent,
                rawBody,
                finishReason);
        // 글로 끝난 응답도 받은 content 를 남긴다 — keepSdkContent 와 같은 까닭
        if (!partsOf(rawContentMap).isEmpty()) {
            result.setRawProviderContent(rawContentMap);
        }
        setHttpUsage(result, responseDto);
        return result;
    }

    /** 받아쓰기 전용 모델의 답 — HTTP 응답 본문과 SDK 응답의 JSON 이 같은 꼴이다. 글로 읽히지 않는 답은 던진다. */
    LlmResponse parseTranscription(String rawBody) throws JsonProcessingException {
        GeminiResponseDto response = objectMapper.readValue(rawBody, GeminiResponseDto.class);
        if (response.hasError()) {
            throw new LlmResponseParseException("Gemini API error: " + response.getError().getMessage(), "Gemini");
        }
        JsonNode candidate = objectMapper.readTree(rawBody).path("candidates").path(0);
        if (!candidate.isObject()) {
            throw new LlmEmptyResponseException("Gemini response has no candidates", "Gemini");
        }
        FinishReason finishReason = FinishReason.fromGemini(candidate.path("finishReason").asText(null));
        String text = GeminiTranscription.textOf(candidate.path("content").path("parts"));
        if (text == null && finishReason == FinishReason.STOP) {
            throw new LlmResponseParseException("Gemini transcription has no part this client reads", "Gemini");
        }
        LlmResponse result = LlmResponse.ofText(text == null ? "" : text, null, rawBody, finishReason);
        setHttpUsage(result, response);
        return result;
    }

    /**
     * SDK 응답에서 model Content 객체를 추출한다.
     * thought signature 등 provider 고유 메타데이터를 round-trip 보존하기 위해 사용.
     */
    private Content extractModelContent(GenerateContentResponse response) {
        try {
            Optional<List<Candidate>> candidatesOpt = response.candidates();
            if (candidatesOpt.isPresent() && !candidatesOpt.get().isEmpty()) {
                return candidatesOpt.get().get(0).content().orElse(null);
            }
        } catch (Exception e) {
            log.debug("Failed to extract model Content from SDK response: {}", e.getMessage());
        }
        return null;
    }

    // 글로 끝난 응답도 받은 Content 를 남긴다 — 빠지면 이 턴은 다음 요청에서 글만으로 다시 세워져 생각 조각과 서명을 잃는다.
    // parts 가 빈 Content 는 되돌리면 Gemini 가 400 으로 거부해 남기지 않는다.
    private static void keepSdkContent(LlmResponse result, Content modelContent) {
        if (modelContent != null && modelContent.parts().map(parts -> !parts.isEmpty()).orElse(false)) {
            result.setRawProviderContent(modelContent);
        }
    }

    /**
     * SDK functionCalls() 실패 시 rawBody JSON에서 직접 functionCall을 파싱하는 fallback.
     * args 파싱 실패 시에도 function name만으로 ToolCall을 생성하여 정상 flow를 유지한다.
     * {@code modelContent} 는 null 허용 — 있으면 다음 turn 에 그대로 되돌려 thought signature 를 잃지 않는다.
     */
    private LlmResponse parseFunctionCallsFromRawJson(String rawBody, String textContent, String thinkingContent,
                                                      Content modelContent) {
        List<ToolCall> toolCalls = List.of();
        try {
            toolCalls = extractFunctionCalls(partsOf(firstCandidateContent(rawBody)));
        } catch (Exception e) {
            log.warn("Raw JSON fallback 파싱 실패: {} (length={})", e.getClass().getSimpleName(), bodyLength(rawBody));
        }

        if (!toolCalls.isEmpty()) {
            log.info("Raw JSON fallback으로 functionCall {} 개 추출 성공", toolCalls.size());
            LlmResponse result = LlmResponse.ofToolCalls(toolCalls, textContent, thinkingContent, rawBody);
            result.setRawProviderContent(modelContent);
            return result;
        }

        if (textContent != null && !textContent.isBlank()) {
            log.warn("Raw JSON fallback: functionCall 없음, text 응답으로 반환");
            LlmResponse result = LlmResponse.ofText(textContent.trim(), thinkingContent, rawBody);
            keepSdkContent(result, modelContent);
            return result;
        }

        throw new LlmResponseParseException("MALFORMED_FUNCTION_CALL: SDK와 raw JSON 파싱 모두 실패. rawBody 길이=" + (rawBody != null ? rawBody.length() : 0), "Gemini");
    }

    /** raw 응답 JSON 의 {@code candidates[0].content} — 없으면 null. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> firstCandidateContent(String rawBody) throws JsonProcessingException {
        Map<String, Object> rawMap = objectMapper.readValue(rawBody, Map.class);
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) rawMap.get("candidates");
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        return (Map<String, Object>) candidates.get(0).get("content");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> partsOf(Map<String, Object> contentMap) {
        if (contentMap == null) {
            return List.of();
        }
        List<Map<String, Object>> parts = (List<Map<String, Object>>) contentMap.get("parts");
        return parts != null ? parts : List.of();
    }

    /**
     * args 가 Map 이 아니어도 호출을 버리지 않고 {@link ToolCall#unparsedArguments} 로 싣는다 — 버리면 응답 전체가
     * text 로 떨어지고, 실으면 node 가 ARGS_PARSE_ERROR 로 모델에 되돌려 다시 부르게 한다.
     */
    @SuppressWarnings("unchecked")
    private static List<ToolCall> extractFunctionCalls(List<Map<String, Object>> parts) {
        List<ToolCall> toolCalls = new ArrayList<>();
        for (Map<String, Object> part : parts) {
            // containsKey 로 거르면 {"functionCall": null} 이 통과해 다음 줄에서 NPE 가 난다.
            // 한 번만 조회하고 값으로 판정한다.
            Map<String, Object> funcCall = (Map<String, Object>) part.get("functionCall");
            if (funcCall == null) {
                continue;
            }
            String funcName = (String) funcCall.get("name");
            Map<String, Object> args;
            try {
                args = (Map<String, Object>) funcCall.getOrDefault("args", new HashMap<>());
            } catch (ClassCastException cce) {
                args = ToolCall.unparsedArguments(funcCall.get("args"));
                log.warn("functionCall '{}' args 파싱 실패, raw args 포함: {}", funcName, cce.getClass().getSimpleName());
            }
            toolCalls.add(ToolCall.builder()
                    .id(GeminiCallIds.idOrName(funcCall.get("id") instanceof String id ? id : null, funcName))
                    .name(funcName)
                    .arguments(args)
                    .build());
        }
        return toolCalls;
    }

    private void setSdkUsage(LlmResponse result, GenerateContentResponse response) {
        try {
            response.usageMetadata().ifPresent(meta -> {
                TokenUsage.TokenUsageBuilder builder = TokenUsage.builder().provider("gemini");
                meta.promptTokenCount().ifPresent(builder::inputTokens);
                meta.candidatesTokenCount().ifPresent(builder::outputTokens);
                meta.totalTokenCount().ifPresent(builder::totalTokens);
                meta.thoughtsTokenCount().ifPresent(v -> builder.thinkingTokens(v));
                meta.cachedContentTokenCount().ifPresent(v -> builder.cachedInputTokens(v > 0 ? v : null));
                result.setUsage(builder.build());
            });
        } catch (Exception e) {
            log.debug("Failed to extract usage from Gemini SDK response: {}", e.toString());
        }
    }

    private void setHttpUsage(LlmResponse result, GeminiResponseDto responseDto) {
        if (responseDto.getUsageMetadata() != null) {
            GeminiResponseDto.UsageMetadata u = responseDto.getUsageMetadata();
            result.setUsage(TokenUsage.builder()
                    .inputTokens(u.getPromptTokenCount())
                    .outputTokens(u.getCandidatesTokenCount())
                    .totalTokens(u.getTotalTokenCount())
                    .thinkingTokens(u.getThoughtsTokenCount() > 0 ? u.getThoughtsTokenCount() : null)
                    .cachedInputTokens(u.getCachedContentTokenCount() > 0 ? u.getCachedContentTokenCount() : null)
                    .provider("gemini")
                    .build());
        }
    }
}
