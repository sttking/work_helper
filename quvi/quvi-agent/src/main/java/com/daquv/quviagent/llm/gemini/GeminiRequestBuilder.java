package com.daquv.quviagent.llm.gemini;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.AudioPart;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.daquv.quviagent.llm.common.ImagesUnsupportedException;
import com.daquv.quviagent.llm.common.ToolChoiceMappers;
import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

@Slf4j
class GeminiRequestBuilder {

    Map<String, Object> buildStructuredRequest(LlmConfig llmConfig, LlmRequest request) {
        if (log.isDebugEnabled()) {
            if (request.getSystemPrompt() != null && !request.getSystemPrompt().isBlank()) {
                int systemLength = request.getSystemPrompt().length();
                log.debug("GeminiRequest structured systemPrompt length: {}", systemLength);
            }
            for (LlmMessage msg : request.getMessages()) {
                int contentLength = bodyLength(msg.getContent());
                log.debug("GeminiRequest structured message [role={}] length: {}",
                        msg.getRole(), contentLength);
            }
        }
        if (GeminiTranscription.applies(llmConfig, request)) {
            return transcriptionRequest(request);
        }
        Map<String, Object> requestBody = new HashMap<>();

        // system_instruction
        if (request.getSystemPrompt() != null && !request.getSystemPrompt().isBlank()) {
            Map<String, Object> systemInstruction = new HashMap<>();
            List<Map<String, Object>> parts = new ArrayList<>();
            Map<String, Object> part = new HashMap<>();
            part.put("text", request.getSystemPrompt());
            parts.add(part);
            systemInstruction.put("parts", parts);
            requestBody.put("system_instruction", systemInstruction);
        }

        // contents
        // 연속된 tool 메시지는 하나의 content 에 functionResponse N파트로 병합한다.
        // 병렬 tool-call 시 직전 model 턴의 functionCall N파트와 개수를 맞춰야 Gemini native 가
        // 요청을 거부하지 않는다("number of function response parts is equal to the number of
        // function call parts"). SDK 경로(GeminiSdkDelegate.convertMessages)와 동일한 병합 구조.
        List<Map<String, Object>> contents = new ArrayList<>();
        List<Map<String, Object>> pendingToolParts = new ArrayList<>();
        GeminiCallIds callIds = new GeminiCallIds();
        for (LlmMessage msg : request.getMessages()) {
            if ("tool".equals(msg.getRole())) {
                // tool 메시지는 버퍼에 모아둠 (뒤에서 단일 content 로 flush)
                Map<String, Object> funcResponsePart = new HashMap<>();
                Map<String, Object> funcResponse = new HashMap<>();
                funcResponse.put("name", callIds.nameFor(msg.getToolCallId()));
                String wireId = callIds.wireIdFor(msg.getToolCallId());
                if (wireId != null) {
                    funcResponse.put("id", wireId);
                }
                Map<String, Object> responseContent = new HashMap<>();
                responseContent.put("result", msg.getContent());
                funcResponse.put("response", responseContent);
                funcResponsePart.put("functionResponse", funcResponse);
                pendingToolParts.add(funcResponsePart);
                continue;
            }

            // tool 이 아닌 메시지가 오면 버퍼에 쌓인 tool 응답을 하나의 content 로 flush
            flushPendingToolParts(contents, pendingToolParts);

            Map<String, Object> contentMap = new HashMap<>();
            if ("user".equals(msg.getRole())) {
                contentMap.put("role", "user");
                List<Map<String, Object>> parts;
                if (msg.hasMultimodalParts()) {
                    parts = toGeminiHttpParts(msg.getParts());
                } else {
                    parts = new ArrayList<>();
                    Map<String, Object> part = new HashMap<>();
                    part.put("text", msg.getContent());
                    parts.add(part);
                }
                contentMap.put("parts", parts);
            } else if (GeminiHistory.isModelTurn(msg)) {
                callIds.register(msg.getToolCalls());
                // 원본 content Map이 보존되어 있으면 그대로 사용 (thought signature 등 provider 메타데이터 보존)
                if (msg.getRawProviderContent() instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> rawContent = (Map<String, Object>) msg.getRawProviderContent();
                    contentMap.putAll(rawContent);
                } else {
                    contentMap.put("role", "model");
                    List<Map<String, Object>> parts = new ArrayList<>();
                    for (GeminiHistory.ModelPart part : GeminiHistory.modelParts(msg)) {
                        if (part instanceof GeminiHistory.Thought thought) {
                            parts.add(thoughtPart(thought));
                        } else if (part instanceof GeminiHistory.Text text) {
                            parts.add(new HashMap<>(Map.of("text", text.text())));
                        } else if (part instanceof GeminiHistory.Call call) {
                            Map<String, Object> funcCall = new HashMap<>();
                            funcCall.put("name", call.call().getName());
                            funcCall.put("args", call.call().getArguments());
                            if (call.wireId() != null) {
                                funcCall.put("id", call.wireId());
                            }
                            Map<String, Object> funcCallPart = new HashMap<>();
                            funcCallPart.put("functionCall", funcCall);
                            parts.add(funcCallPart);
                        }
                    }
                    contentMap.put("parts", parts);
                }
            }

            // 빈 parts 방지 — Gemini 는 parts 가 0개인 content 를 400
            // ("must include at least one parts field") 으로 거부한다. content 도 toolCalls 도 없는
            // assistant 턴(예: MALFORMED_FUNCTION_CALL 로 끊긴 응답)이 히스토리에 남으면 그 뒤의
            // 모든 호출이 죽으므로, 재시도가 성공할 수 없게 된다. user·model 이 아닌 role(system 등)은
            // parts 없이 빈 Map 으로 남으므로 같이 거른다. SDK 경로(GeminiSdkDelegate)와 같은 처리.
            Object parts = contentMap.get("parts");
            if (parts == null || (parts instanceof List<?> list && list.isEmpty())) {
                continue;
            }
            contents.add(contentMap);
        }
        // 마지막에 남은 tool 응답 flush (마지막 메시지가 tool 인 경우)
        flushPendingToolParts(contents, pendingToolParts);
        requestBody.put("contents", contents);

        // tools -> functionDeclarations
        if (request.hasTools()) {
            List<Map<String, Object>> toolsList = new ArrayList<>();
            Map<String, Object> toolsObj = new HashMap<>();
            List<Map<String, Object>> functionDeclarations = new ArrayList<>();
            for (ToolDefinition toolDef : request.getTools()) {
                Map<String, Object> funcDecl = new HashMap<>();
                funcDecl.put("name", toolDef.getName());
                funcDecl.put("description", toolDef.getDescription());
                // parameters 는 Gemini 의 OpenAPI 부분집합이라 tool schema 의 additionalProperties·type 배열·
                // uniqueItems 를 받으면 요청 전체를 400 으로 거부한다. SDK 경로(GeminiSdkDelegate)와 같은 필드.
                if (toolDef.getParameters() != null) {
                    funcDecl.put("parametersJsonSchema", toolDef.getParameters());
                }
                functionDeclarations.add(funcDecl);
            }
            toolsObj.put("functionDeclarations", functionDeclarations);
            toolsList.add(toolsObj);
            requestBody.put("tools", toolsList);
        }

        // toolConfig (tool_choice → functionCallingConfig 매핑, Specific 은 allowedFunctionNames 로)
        if (request.hasTools()) {
            Map<String, Object> functionCallingConfig =
                    ToolChoiceMappers.toGeminiFunctionCallingConfig(request.getToolChoice());
            if (functionCallingConfig != null) {
                Map<String, Object> toolConfig = new HashMap<>();
                toolConfig.put("functionCallingConfig", functionCallingConfig);
                requestBody.put("toolConfig", toolConfig);
            }
        }

        // generationConfig
        Map<String, Object> generationConfig = new HashMap<>();
        generationConfig.put("temperature", llmConfig.getTemperature());
        Integer maxOutputTokens = request.effectiveMaxTokens(llmConfig);
        if (maxOutputTokens != null) {
            generationConfig.put("maxOutputTokens", maxOutputTokens);
        }
        if (llmConfig.getTopP() != null) {
            generationConfig.put("topP", llmConfig.getTopP());
        }
        if (llmConfig.getTopK() != null) {
            generationConfig.put("topK", llmConfig.getTopK());
        }

        GeminiThinkingConfig.applyHttpThinkingConfig(llmConfig, generationConfig);

        // response_format
        if (request.hasResponseFormat()) {
            generationConfig.put("responseMimeType", "application/json");
            generationConfig.put("responseJsonSchema", request.getResponseFormat().getSchema());
        }

        requestBody.put("generationConfig", generationConfig);

        return requestBody;
    }

    private Map<String, Object> transcriptionRequest(LlmRequest request) {
        List<Map<String, Object>> contents = new ArrayList<>();
        for (LlmMessage message : GeminiTranscription.messages(request)) {
            contents.add(Map.of("role", "user", "parts", toGeminiHttpParts(message.getParts())));
        }
        return Map.of("contents", contents, "generationConfig", GeminiTranscription.generationConfig(request));
    }

    /**
     * Gemini API 는 사고 조각에 서명을 요구한다. 서명이 없거나 읽히지 않으면 400 을 피하려고 글 조각으로 낮춘다 — SDK 경로와 같은 판정.
     */
    private static Map<String, Object> thoughtPart(GeminiHistory.Thought thought) {
        Map<String, Object> part = new HashMap<>();
        part.put("text", thought.text());
        if (thought.signature() == null || thought.signature().isBlank()) {
            log.warn("Thinking content present but signature missing. Fallback to text to avoid API error.");
            return part;
        }
        try {
            Base64.getDecoder().decode(thought.signature());
        } catch (IllegalArgumentException e) {
            log.warn("Failed to decode thinking signature: {}. Fallback to text.", e.getMessage());
            return part;
        }
        part.put("thought", true);
        part.put("thoughtSignature", thought.signature());
        return part;
    }

    /**
     * 버퍼에 모인 연속 tool 응답(functionResponse) 파트들을 role=user content 1개로 flush.
     * 병렬 tool-call 시 직전 model 턴의 functionCall 개수와 functionResponse 개수를 맞춘다.
     * 버퍼가 비어 있으면 no-op. flush 후 버퍼는 비운다.
     */
    private void flushPendingToolParts(List<Map<String, Object>> contents,
                                       List<Map<String, Object>> pendingToolParts) {
        if (pendingToolParts.isEmpty()) {
            return;
        }
        Map<String, Object> contentMap = new HashMap<>();
        contentMap.put("role", "user");
        contentMap.put("parts", new ArrayList<>(pendingToolParts));
        contents.add(contentMap);
        pendingToolParts.clear();
    }

    /**
     * Gemini REST parts 포맷: {@code [{text:"..."}, {inlineData:{mimeType, data(base64)}}]}
     */
    private List<Map<String, Object>> toGeminiHttpParts(List<LlmContent> contentParts) {
        List<Map<String, Object>> parts = new ArrayList<>();
        for (LlmContent part : contentParts) {
            if (part instanceof TextPart tp) {
                Map<String, Object> textPart = new HashMap<>();
                textPart.put("text", tp.getText());
                parts.add(textPart);
            } else if (part instanceof ImagePart ip) {
                parts.add(inlineDataPart(ip.getMediaType(), ip.toBase64()));
            } else if (part instanceof AudioPart ap) {
                // 오디오도 같은 inlineData 다 — 모델은 mimeType 으로 가른다 (dictation).
                parts.add(inlineDataPart(ap.getMediaType(), ap.toBase64()));
            } else {
                throw new ImagesUnsupportedException("gemini",
                        "unknown content part type: " + part.getClass().getName());
            }
        }
        return parts;
    }

    private static Map<String, Object> inlineDataPart(String mimeType, String base64) {
        Map<String, Object> inlineData = new HashMap<>();
        inlineData.put("mimeType", mimeType);
        inlineData.put("data", base64);
        Map<String, Object> part = new HashMap<>();
        part.put("inlineData", inlineData);
        return part;
    }
}
