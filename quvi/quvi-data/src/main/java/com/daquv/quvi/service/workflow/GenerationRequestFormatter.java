package com.daquv.quvi.service.workflow;

import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ResponseFormatDto;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.dto.tool.ImagePart;
import com.daquv.quvi.dto.tool.MessageContent;
import com.daquv.quvi.dto.tool.TextPart;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.daquv.quvi.util.JsonMappers;

import java.util.List;
import java.util.Locale;

import static com.daquv.quvi.service.workflow.GenerationRequestText.ASSISTANT;
import static com.daquv.quvi.service.workflow.GenerationRequestText.ASSISTANT_TOOL_CALLS;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_MESSAGES;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_RESPONSE_FORMAT;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_SYSTEM_PROMPT;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_TOOLS;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_TOOL_CHOICE;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SEPARATOR;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_CALL_ARGS;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_CALL_LINE;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_RESULT;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_RESULT_ID_PREFIX;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_RESULT_ID_SUFFIX;
import static com.daquv.quvi.service.workflow.GenerationRequestText.USER;

/**
 * LLM 요청을 디버깅용 텍스트로 포맷팅하는 유틸리티
 */
public class GenerationRequestFormatter {

    private static final ObjectMapper objectMapper = JsonMappers.DEFAULT;

    private GenerationRequestFormatter() {
    }

    private static String sectionHeader(String name) {
        return SEPARATOR + " " + name + " " + SEPARATOR + "\n";
    }

    /**
     * Simple nodes용 - 시스템 프롬프트(전체 프롬프트)만 있는 경우
     */
    public static String format(String systemPrompt) {
        return sectionHeader(SECTION_SYSTEM_PROMPT) + (systemPrompt != null ? systemPrompt : "");
    }

    /**
     * Workflow nodes용 - 프롬프트 + responseFormat이 있는 경우
     */
    public static String format(String systemPrompt, ResponseFormatDto responseFormat) {
        StringBuilder sb = new StringBuilder();
        sb.append(sectionHeader(SECTION_SYSTEM_PROMPT));
        sb.append(systemPrompt != null ? systemPrompt : "");
        appendResponseFormat(sb, responseFormat);
        return sb.toString().stripTrailing();
    }

    /**
     * 저장된 필드(구조화 기록)에서 같은 텍스트를 다시 만드는 자리 — {@code toolChoice} 는 {@code toString()} 으로 찍는다.
     */
    public static String format(String systemPrompt, List<ConversationMessage> messages, List<ToolDefinition> tools,
                                Object toolChoice, ResponseFormatDto responseFormat) {
        StringBuilder sb = new StringBuilder();

        // System Prompt
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            sb.append(sectionHeader(SECTION_SYSTEM_PROMPT));
            sb.append(systemPrompt).append("\n\n");
        }

        // Messages
        if (messages != null && !messages.isEmpty()) {
            sb.append(sectionHeader(SECTION_MESSAGES));
            for (ConversationMessage msg : messages) {
                formatMessage(sb, msg);
                sb.append("\n");
            }
        }

        // Tools
        if (tools != null && !tools.isEmpty()) {
            sb.append(sectionHeader(SECTION_TOOLS));
            for (ToolDefinition tool : tools) {
                sb.append("  [TOOL] ").append(tool.getName()).append("\n");
                if (tool.getDescription() != null) {
                    sb.append("    description: ").append(tool.getDescription()).append("\n");
                }
                if (tool.getParameters() != null) {
                    try {
                        String paramsJson = objectMapper.writerWithDefaultPrettyPrinter()
                                .writeValueAsString(tool.getParameters());
                        sb.append("    parameters: ").append(paramsJson).append("\n");
                    } catch (Exception e) {
                        sb.append("    parameters: ").append(tool.getParameters()).append("\n");
                    }
                }
                sb.append("\n");
            }
        }

        // Tool Choice
        if (toolChoice != null) {
            sb.append(sectionHeader(SECTION_TOOL_CHOICE));
            sb.append(toolChoice).append("\n");
        }

        // Response Format
        appendResponseFormat(sb, responseFormat);

        return sb.toString().stripTrailing();
    }

    private static void appendResponseFormat(StringBuilder sb, ResponseFormatDto responseFormat) {
        if (responseFormat == null || responseFormat.getSchema() == null) return;
        sb.append("\n").append(sectionHeader(SECTION_RESPONSE_FORMAT));
        sb.append("  name: ").append(responseFormat.getName()).append("\n");
        try {
            String schemaJson = objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(responseFormat.getSchema());
            sb.append("  schema: ").append(schemaJson).append("\n");
        } catch (Exception e) {
            sb.append("  schema: ").append(responseFormat.getSchema()).append("\n");
        }
    }

    private static void formatMessage(StringBuilder sb, ConversationMessage msg) {
        if (msg == null) return;

        String role = msg.getRole();
        if ("user".equals(role)) {
            sb.append(USER).append("\n");
            // 멀티모달 user 메시지는 텍스트·이미지가 parts에 있고 content는 null이다
            // (ConversationMessage.userMultimodal). parts를 무시하면 지시 텍스트까지 통째로 누락되어
            // 발화 상세(generation.question)가 빈 [USER]로 찍히는 회귀가 발생한다.
            if (msg.hasMultimodalParts()) {
                appendParts(sb, msg.getParts());
            } else if (msg.getContent() != null) {
                sb.append(msg.getContent()).append("\n");
            }
        } else if ("assistant".equals(role)) {
            List<ToolCall> toolCalls = msg.getToolCalls();
            if (toolCalls != null && !toolCalls.isEmpty()) {
                sb.append(ASSISTANT_TOOL_CALLS).append("\n");
                for (ToolCall tc : toolCalls) {
                    sb.append(TOOL_CALL_LINE).append(tc.getName());
                    if (tc.getArguments() != null) {
                        try {
                            sb.append(TOOL_CALL_ARGS)
                              .append(objectMapper.writeValueAsString(tc.getArguments()));
                        } catch (Exception e) {
                            sb.append(TOOL_CALL_ARGS).append(tc.getArguments());
                        }
                    }
                    sb.append("\n");
                }
            } else {
                sb.append(ASSISTANT).append("\n");
                if (msg.getContent() != null) {
                    sb.append(msg.getContent()).append("\n");
                }
            }
        } else if ("tool".equals(role)) {
            sb.append(TOOL_RESULT);
            if (msg.getToolCallId() != null) {
                sb.append(TOOL_RESULT_ID_PREFIX).append(msg.getToolCallId()).append(TOOL_RESULT_ID_SUFFIX);
            }
            sb.append("\n");
            if (msg.getContent() != null) {
                sb.append(msg.getContent()).append("\n");
            }
        } else {
            sb.append("[").append(role != null ? role.toUpperCase(Locale.ROOT) : "UNKNOWN").append("]\n");
            if (msg.getContent() != null) {
                sb.append(msg.getContent()).append("\n");
            }
        }
    }

    /** 멀티모달 parts 를 {@link #format} 이 찍는 그대로의 글로 — 기록에는 이 글이 content 로 남는다(바이트는 남기지 않는다). */
    public static String renderParts(List<MessageContent> parts) {
        StringBuilder sb = new StringBuilder();
        appendParts(sb, parts);
        return sb.toString().stripTrailing();
    }

    /**
     * 멀티모달 parts를 디버깅 텍스트로 렌더한다.
     * 이미지는 마커(mediaType + 바이트 수)만 남긴다 — base64/원본 바이트는 절대 출력하지 않는다.
     * generation.question은 text_store(VARCHAR 4000 분할)에 저장되므로 수 MB 페이로드를 넣으면
     * 저장소가 폭발한다. {@link ImagePart}도 "큰 payload를 로그에 남기지 않음"을 명시한다.
     */
    private static void appendParts(StringBuilder sb, List<MessageContent> parts) {
        if (parts == null) return;
        for (MessageContent part : parts) {
            if (part instanceof TextPart tp) {
                if (tp.getText() != null) {
                    sb.append(tp.getText()).append("\n");
                }
            } else if (part instanceof ImagePart ip) {
                sb.append("[IMAGE ").append(ip.getMediaType())
                        .append(", ").append(ip.getData().length).append(" bytes]\n");
            } else if (part != null) {
                sb.append("[").append(part.getClass().getSimpleName()).append("]\n");
            }
        }
    }
}
