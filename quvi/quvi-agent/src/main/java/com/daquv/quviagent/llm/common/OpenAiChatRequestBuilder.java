package com.daquv.quviagent.llm.common;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.EffortLevel;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.AudioPart;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * OpenAI Chat Completions 요청 body 의 공통 core — messages·tools·tool_choice·parallel_tool_calls·
 * response_format·stream. provider 는 {@link Flavor} 로 자기 차이만 넘기고, 이 builder 밖에서 얹는 것은
 * 그 provider 전용 field(vLLM 의 thinking 제어 등)뿐이다.
 */
@Slf4j
public final class OpenAiChatRequestBuilder {

    /**
     * provider 사이의 차이 축.
     *
     * @param provider                  오류 문구와 log 에 쓰는 이름
     * @param maxTokensField            출력 token 상한을 싣는 field 이름
     * @param effortReplacesTemperature effort 가 설정되면 temperature 대신 {@code reasoning_effort} 를 싣는가
     */
    public record Flavor(String provider, String maxTokensField, boolean effortReplacesTemperature) {
    }

    private OpenAiChatRequestBuilder() {
    }

    public static Map<String, Object> build(ObjectMapper objectMapper, LlmConfig llmConfig, LlmRequest request,
                                            boolean stream, Flavor flavor) throws JsonProcessingException {
        List<Map<String, Object>> messages = new ArrayList<>();

        if (request.getSystemPrompt() != null && !request.getSystemPrompt().isBlank()) {
            Map<String, Object> systemMsg = new HashMap<>();
            systemMsg.put("role", "system");
            systemMsg.put("content", request.getSystemPrompt());
            messages.add(systemMsg);
        }

        for (LlmMessage msg : request.getMessages()) {
            Map<String, Object> msgMap = new HashMap<>();
            msgMap.put("role", msg.getRole());

            if ("assistant".equals(msg.getRole()) && msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
                if (msg.getContent() != null) {
                    msgMap.put("content", msg.getContent());
                }
                List<Map<String, Object>> toolCallsList = new ArrayList<>();
                for (ToolCall tc : msg.getToolCalls()) {
                    Map<String, Object> tcMap = new HashMap<>();
                    tcMap.put("id", tc.getId());
                    tcMap.put("type", "function");
                    Map<String, Object> funcMap = new HashMap<>();
                    funcMap.put("name", tc.getName());
                    funcMap.put("arguments", objectMapper.writeValueAsString(tc.getArguments()));
                    tcMap.put("function", funcMap);
                    // 응답에 있었을 때만 되돌려준다 (Gemini thought signature round-trip). 없으면 키 자체를
                    // 싣지 않아, 그런 응답을 내지 않는 provider 의 요청 body 는 바뀌지 않는다.
                    if (tc.getExtraContent() != null && !tc.getExtraContent().isEmpty()) {
                        tcMap.put("extra_content", tc.getExtraContent());
                    }
                    toolCallsList.add(tcMap);
                }
                msgMap.put("tool_calls", toolCallsList);
            } else if ("tool".equals(msg.getRole())) {
                msgMap.put("content", msg.getContent());
                msgMap.put("tool_call_id", msg.getToolCallId());
            } else if (msg.hasMultimodalParts()) {
                msgMap.put("content", toContentBlocks(msg.getParts(), flavor.provider()));
            } else {
                msgMap.put("content", msg.getContent());
            }
            // 대화 전체의 생각을 받은 field 이름 그대로 되돌린다 — 지금 tool loop 것만 보내면 이전 생각을 요구하는
            // 서버(DeepSeek 은 tools 요청에서 400)가 깨진다. 무엇을 그릴지는 모델의 chat template 이 정한다.
            if ("assistant".equals(msg.getRole()) && msg.getReasoningField() != null
                    && msg.getThinking() != null && !msg.getThinking().isEmpty()) {
                msgMap.put(msg.getReasoningField(), msg.getThinking());
            }
            // OpenRouter 는 평문 옆에 구조화된 생각(서명·암호문 포함)도 받아 원래 모델에 그대로 넘긴다 — 순서나 내용을
            // 바꾸면 서명이 맞지 않으니 받은 목록을 그대로 싣는다.
            if ("assistant".equals(msg.getRole()) && msg.getReasoningDetails() != null
                    && !msg.getReasoningDetails().isEmpty()) {
                msgMap.put("reasoning_details", msg.getReasoningDetails());
            }

            messages.add(msgMap);
        }

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", llmConfig.getModelName());
        requestBody.put("messages", messages);
        Integer maxTokens = request.effectiveMaxTokens(llmConfig);
        if (maxTokens != null) {
            requestBody.put(flavor.maxTokensField(), maxTokens);
        }

        if (stream) {
            requestBody.put("stream", true);
            // usage 를 stream 마지막 frame 에 싣게 한다
            Map<String, Object> streamOptions = new HashMap<>();
            streamOptions.put("include_usage", true);
            requestBody.put("stream_options", streamOptions);
        }

        // reasoning model 은 temperature 를 받지 않는다 — effort 가 있으면 그것만 싣는다
        EffortLevel effort = flavor.effortReplacesTemperature()
                ? EffortLevel.fromString(llmConfig.getEffortLevel()) : null;
        if (effort != null) {
            requestBody.put("reasoning_effort", effort.toGptEffort());
            log.debug("{} reasoning_effort set: {}", flavor.provider(), effort.toGptEffort());
        } else {
            requestBody.put("temperature", llmConfig.getTemperature());
        }
        // 정한 층이 없으면 싣지 않는다 — vLLM 은 그때 모델의 권장값(generation_config)을 쓴다
        if (llmConfig.getTopP() != null) {
            requestBody.put("top_p", llmConfig.getTopP());
        }
        if (llmConfig.getTopK() != null) {
            requestBody.put("top_k", llmConfig.getTopK());
        }

        if (request.hasTools()) {
            List<Map<String, Object>> tools = new ArrayList<>();
            for (ToolDefinition toolDef : request.getTools()) {
                Map<String, Object> toolMap = new HashMap<>();
                toolMap.put("type", "function");
                Map<String, Object> funcMap = new HashMap<>();
                funcMap.put("name", toolDef.getName());
                funcMap.put("description", toolDef.getDescription());
                funcMap.put("parameters", toolDef.getParameters());
                toolMap.put("function", funcMap);
                tools.add(toolMap);
            }
            requestBody.put("tools", tools);

            Object toolChoiceValue = ToolChoiceMappers.toOpenAi(request.getToolChoice());
            if (toolChoiceValue != null) {
                requestBody.put("tool_choice", toolChoiceValue);
            }
            if (request.getParallelToolCalls() != null) {
                requestBody.put("parallel_tool_calls", request.getParallelToolCalls());
            }
        }

        if (request.hasResponseFormat()) {
            Map<String, Object> responseFormat = new HashMap<>();
            responseFormat.put("type", "json_schema");
            Map<String, Object> jsonSchema = new HashMap<>();
            jsonSchema.put("name", request.getResponseFormat().getName());
            jsonSchema.put("schema", request.getResponseFormat().getSchema());
            jsonSchema.put("strict", true);
            responseFormat.put("json_schema", jsonSchema);
            requestBody.put("response_format", responseFormat);
        }

        return requestBody;
    }

    /** {@code [{type:"text", text:"..."}, {type:"image_url", image_url:{url:"data:image/png;base64,..."}}, {type:"input_audio", input_audio:{data, format}}]} */
    private static List<Map<String, Object>> toContentBlocks(List<LlmContent> parts, String provider) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (LlmContent part : parts) {
            if (part instanceof TextPart tp) {
                Map<String, Object> textBlock = new HashMap<>();
                textBlock.put("type", "text");
                textBlock.put("text", tp.getText());
                blocks.add(textBlock);
            } else if (part instanceof ImagePart ip) {
                Map<String, Object> imageBlock = new HashMap<>();
                imageBlock.put("type", "image_url");
                Map<String, Object> imageUrl = new HashMap<>();
                imageUrl.put("url", "data:" + ip.getMediaType() + ";base64," + ip.toBase64());
                imageBlock.put("image_url", imageUrl);
                blocks.add(imageBlock);
            } else if (part instanceof AudioPart ap) {
                // 오디오를 받는 chat 모델(vLLM 의 Ultravox·Qwen-Omni, Gemini 의 OpenAI 호환 경로)의 꼴 — 받는지는 모델이 정한다
                Map<String, Object> audioBlock = new HashMap<>();
                audioBlock.put("type", "input_audio");
                Map<String, Object> inputAudio = new HashMap<>();
                inputAudio.put("data", ap.toBase64());
                inputAudio.put("format", ap.format());
                audioBlock.put("input_audio", inputAudio);
                blocks.add(audioBlock);
            } else {
                throw new ImagesUnsupportedException(provider,
                        "unknown content part type: " + part.getClass().getName());
            }
        }
        return blocks;
    }
}
