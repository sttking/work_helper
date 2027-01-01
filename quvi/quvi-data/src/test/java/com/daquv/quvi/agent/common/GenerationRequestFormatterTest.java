package com.daquv.quvi.agent.common;

import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.dto.tool.ImagePart;
import com.daquv.quvi.dto.tool.MessageContent;
import com.daquv.quvi.dto.tool.TextPart;
import com.daquv.quvi.service.workflow.GenerationRequestFormatter;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — `GenerationRequestFormatter` 의 LLM request → human-readable text 직렬화
 *          contract. SYSTEM_PROMPT / USER_MESSAGE / ASSISTANT / TOOL_CALLS / TOOL_RESULT 섹션
 *          헤더 + role 별 content layout. Trace UI / audit log / debug 표시에 사용 — 헤더
 *          포맷 변경 시 `GenerationRequestParser` 의 round-trip 도 같이 깨짐 (페어 잠금:
 *          `GenerationRequestParserTest`).
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: DL-I7
 */
public class GenerationRequestFormatterTest {

    @Test
    public void testFormat_SimpleSystemPrompt_ContainsHeader() {
        // When
        String result = GenerationRequestFormatter.format("You are a helpful assistant");

        // Then
        assertThat(result).contains("========== SYSTEM_PROMPT ==========");
        assertThat(result).contains("You are a helpful assistant");
    }

    @Test
    public void testFormat_NullSystemPrompt_EmptyBody() {
        // When
        String result = GenerationRequestFormatter.format((String) null);

        // Then
        assertThat(result).contains("========== SYSTEM_PROMPT ==========");
    }

    @Test
    public void testFormat_RequestWithMessages_FormatsAllRoles() {
        // Given
        String request = GenerationRequestFormatter.format("system",
                List.of(
                        ConversationMessage.user("hello"),
                        ConversationMessage.assistant("hi there")
                ),
                null, null, null);

        // When
        String result = request;

        // Then
        assertThat(result).contains("[USER]");
        assertThat(result).contains("hello");
        assertThat(result).contains("[ASSISTANT]");
        assertThat(result).contains("hi there");
    }

    /**
     * 회귀 잠금: 이미지 첨부 발화(report refine 등)는 {@code ConversationMessage.userMultimodal}로
     * content=null, 텍스트·이미지는 parts에 담긴다. formatter가 parts를 무시하면 지시 텍스트까지
     * 통째로 누락되어 발화 상세(generation.question)에 빈 [USER]만 남던 2026-06-15 버그.
     * 동시에 base64 본문은 절대 로그에 남기지 않는다(text_store 폭발 방지).
     */
    @Test
    public void testFormat_MultimodalUserMessage_RendersTextAndImageMarker_NoBase64() {
        // Given
        String base64 = Base64.getEncoder().encodeToString(new byte[]{1, 2, 3, 4, 5});
        List<MessageContent> parts = List.of(
                TextPart.of("이 디자인대로 바꿔줘"),
                ImagePart.ofBase64("image/png", base64)
        );
        String request = GenerationRequestFormatter.format(null,
                List.of(ConversationMessage.userMultimodal(parts)),
                null, null, null);

        // When
        String result = request;

        // Then
        assertThat(result).contains("[USER]");
        assertThat(result).contains("이 디자인대로 바꿔줘");
        assertThat(result).contains("[IMAGE");
        assertThat(result).contains("image/png");
        assertThat(result).contains("5 bytes");
        // base64 본문은 절대 직렬화하지 않는다 (text_store 폭발 방지)
        assertThat(result).doesNotContain(base64);
    }

    @Test
    public void testFormat_RequestWithTools_FormatsToolDefinitions() {
        // Given
        ToolDefinition tool = ToolDefinition.builder()
                .name("searchTool")
                .description("Search for data")
                .parameters(Map.of("type", "object"))
                .build();
        String request = GenerationRequestFormatter.format("system",
                List.of(ConversationMessage.user("search")),
                List.of(tool), null, null);

        // When
        String result = request;

        // Then
        assertThat(result).contains("========== TOOLS ==========");
        assertThat(result).contains("[TOOL] searchTool");
        assertThat(result).contains("Search for data");
    }

    @Test
    public void testFormat_RequestWithToolChoice_FormatsToolChoice() {
        // Given
        String request = GenerationRequestFormatter.format("system",
                List.of(ConversationMessage.user("test")),
                null, "required", null);

        // When
        String result = request;

        // Then
        assertThat(result).contains("========== TOOL_CHOICE ==========");
        assertThat(result).contains("required");
    }

    @Test
    public void testFormat_ToolResultMessage_FormatsWithId() {
        // Given
        String request = GenerationRequestFormatter.format(null,
                List.of(
                        ConversationMessage.toolResult("tc-1", "tool output")
                ),
                null, null, null);

        // When
        String result = request;

        // Then
        assertThat(result).contains("[TOOL_RESULT]");
        assertThat(result).contains("tc-1");
        assertThat(result).contains("tool output");
    }

    @Test
    public void testFormat_AssistantWithToolCalls_FormatsToolCalls() {
        // Given
        ToolCall toolCall = ToolCall.builder()
                .id("tc-1")
                .name("myTool")
                .arguments(Map.of("key", "value"))
                .build();
        String request = GenerationRequestFormatter.format(null,
                List.of(
                        ConversationMessage.assistantWithToolCalls(List.of(toolCall), "thinking")
                ),
                null, null, null);

        // When
        String result = request;

        // Then
        assertThat(result).contains("[ASSISTANT_TOOL_CALLS]");
        assertThat(result).contains("myTool");
    }
}
