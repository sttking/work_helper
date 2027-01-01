package com.daquv.quviagent.llm.gpt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.common.ImagesUnsupportedException;
import com.daquv.quviagent.llm.common.ToolChoiceMappers;
import com.daquv.quviagent.llm.config.EffortLevel;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * OpenAI Responses API({@code POST …/v1/responses}) 요청 body. 대화 상태를 서버에 두지 않으므로({@code store:false})
 * 매 요청이 이력 전체를 싣는다.
 */
@Slf4j
class GptRequestBuilder {

    private static final String PROVIDER = "gpt";

    private final ObjectMapper objectMapper;

    GptRequestBuilder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    Map<String, Object> build(LlmConfig llmConfig, LlmRequest request, boolean stream) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", llmConfig.getModelName());
        if (request.getSystemPrompt() != null && !request.getSystemPrompt().isBlank()) {
            body.put("instructions", request.getSystemPrompt());
        }
        body.put("input", inputItems(request.getMessages(), llmConfig.getModelName()));
        Integer maxOutputTokens = request.effectiveMaxTokens(llmConfig);
        if (maxOutputTokens != null) {
            body.put("max_output_tokens", maxOutputTokens);
        }
        body.put("store", false);
        if (request.getCacheKey() != null && !request.getCacheKey().isBlank()) {
            body.put("prompt_cache_key", request.getCacheKey());
        }
        if (stream) {
            body.put("stream", true);
        }

        EffortLevel effort = EffortLevel.fromString(llmConfig.getEffortLevel());
        if (effort != null) {
            // summary 는 요청하지 않는다 — 최신 reasoning 모델의 summary 는 조직 인증을 요구할 수 있어, 미인증 조직에선
            // effort 를 켜는 순간 호출이 실패한다
            Map<String, Object> reasoning = new LinkedHashMap<>();
            reasoning.put("effort", effort.toGptEffort());
            body.put("reasoning", reasoning);
            // store:false 에서는 요청이 달라고 해야 reasoning item 의 encrypted_content 가 응답에 실린다 — 없으면
            // 되돌려 보낼 추론이 없다
            body.put("include", List.of("reasoning.encrypted_content"));
        }
        // OpenAI 는 effort 가 none 이 아닌 요청의 temperature 를 400 으로 거부한다. effort 를 비워도 기본으로 추론하는
        // 모델이 있어, 어느 층도 정하지 않은 제품 기본값은 싣지 않고 모델 기본값에 맡긴다
        if (!llmConfig.isTemperatureDefaulted() && (effort == null || effort == EffortLevel.NONE)) {
            body.put("temperature", llmConfig.getTemperature());
        }

        Map<String, Object> text = new LinkedHashMap<>();
        if (request.hasResponseFormat()) {
            Map<String, Object> format = new LinkedHashMap<>();
            format.put("type", "json_schema");
            format.put("name", request.getResponseFormat().getName());
            format.put("schema", request.getResponseFormat().getSchema());
            format.put("strict", true);
            text.put("format", format);
        }
        if (llmConfig.getVerbosity() != null && !llmConfig.getVerbosity().isBlank()) {
            text.put("verbosity", llmConfig.getVerbosity());
        }
        if (!text.isEmpty()) {
            body.put("text", text);
        }

        if (request.hasTools()) {
            List<Map<String, Object>> tools = new ArrayList<>();
            for (ToolDefinition def : request.getTools()) {
                Map<String, Object> tool = new LinkedHashMap<>();
                tool.put("type", "function");
                tool.put("name", def.getName());
                tool.put("description", def.getDescription());
                tool.put("parameters", def.getParameters());
                // 생략하면 Responses 는 schema 를 strict 로 바꿔 보려 한다 — 선택 인자가 null 로 채워져 오는 등
                // Chat Completions 때와 인자 모양이 달라진다
                tool.put("strict", false);
                tools.add(tool);
            }
            body.put("tools", tools);

            Object toolChoice = ToolChoiceMappers.toOpenAiResponses(request.getToolChoice());
            if (toolChoice != null) {
                body.put("tool_choice", toolChoice);
            }
            if (request.getParallelToolCalls() != null) {
                body.put("parallel_tool_calls", request.getParallelToolCalls());
            }
        }
        return body;
    }

    private List<Map<String, Object>> inputItems(List<LlmMessage> messages, String model) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (LlmMessage msg : messages) {
            if ("assistant".equals(msg.getRole())) {
                addAssistantTurn(items, msg, model);
            } else if ("tool".equals(msg.getRole())) {
                Map<String, Object> output = new LinkedHashMap<>();
                output.put("type", "function_call_output");
                output.put("call_id", msg.getToolCallId());
                output.put("output", msg.getContent() != null ? msg.getContent() : "");
                items.add(output);
            } else {
                Map<String, Object> message = new LinkedHashMap<>();
                message.put("type", "message");
                message.put("role", msg.getRole());
                message.put("content", msg.hasMultimodalParts()
                        ? inputParts(msg.getParts())
                        : List.of(inputText(msg.getContent() != null ? msg.getContent() : "")));
                items.add(message);
            }
        }
        return items;
    }

    private void addAssistantTurn(List<Map<String, Object>> items, LlmMessage msg, String model) {
        List<ToolCall> pendingCalls = msg.getToolCalls() != null
                ? new ArrayList<>(msg.getToolCalls()) : new ArrayList<>();

        if (msg.getRawProviderContent() instanceof ResponsesOutputItems replay && replay.echoesTo(model)) {
            for (Map<String, Object> item : replay.items()) {
                String type = String.valueOf(item.get("type"));
                if ("reasoning".equals(type) || "message".equals(type)) {
                    items.add(item);
                } else if ("function_call".equals(type)) {
                    // 인자는 이력 쪽 값을 싣는다 — 받은 뒤 고쳐졌을 수 있고, 지워진 호출은 결과도 없다
                    Object callId = item.get("call_id");
                    pendingCalls.stream().filter(tc -> callId != null && callId.equals(tc.getId())).findFirst()
                            .ifPresent(tc -> {
                                pendingCalls.remove(tc);
                                items.add(functionCall(tc));
                            });
                }
            }
        } else if (msg.getContent() != null && !msg.getContent().isBlank()) {
            Map<String, Object> outputText = new LinkedHashMap<>();
            outputText.put("type", "output_text");
            outputText.put("text", msg.getContent());
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("type", "message");
            message.put("role", "assistant");
            message.put("content", List.of(outputText));
            items.add(message);
        }

        for (ToolCall tc : pendingCalls) {
            items.add(functionCall(tc));
        }
    }

    private Map<String, Object> functionCall(ToolCall tc) {
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("type", "function_call");
        call.put("call_id", tc.getId());
        call.put("name", tc.getName());
        call.put("arguments", toolArguments(tc));
        return call;
    }

    private String toolArguments(ToolCall tc) {
        try {
            return objectMapper.writeValueAsString(tc.getArguments());
        } catch (JsonProcessingException e) {
            // 인자가 빈 객체로 바뀐 채 LLM 에 재전송된다 — 이력이 조용히 훼손된다.
            log.warn("tool_call 인자 직렬화 실패 — 빈 인자로 전송한다 (tool={}): {}", tc.getName(), e.toString());
            return "{}";
        }
    }

    private static Map<String, Object> inputText(String text) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("type", "input_text");
        part.put("text", text);
        return part;
    }

    private static List<Map<String, Object>> inputParts(List<LlmContent> parts) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (LlmContent part : parts) {
            if (part instanceof TextPart tp) {
                blocks.add(inputText(tp.getText()));
            } else if (part instanceof ImagePart ip) {
                Map<String, Object> image = new LinkedHashMap<>();
                image.put("type", "input_image");
                image.put("image_url", "data:" + ip.getMediaType() + ";base64," + ip.toBase64());
                image.put("detail", "auto");
                blocks.add(image);
            } else {
                throw new ImagesUnsupportedException(PROVIDER,
                        "unknown content part type: " + part.getClass().getName());
            }
        }
        return blocks;
    }
}
