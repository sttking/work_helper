package com.daquv.quvi.service.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.workflow.GenerationRequestFormatter;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ResponseFormatDto;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.dto.tool.ToolDefinition;

/**
 * Purpose: invariant — 기록된 Generation 의 입력 필드 이름은 text_store 상한 안이고, 필드로 나뉘기 전의 기록(글 하나)을 되읽으면 같은
 * 메시지가 나오며, 앞 호출과 이어지는 앞쪽 메시지만 재사용으로 센다.
 */
class GenerationInputTest {

    private static final int FIELD_NAME_MAX = 30;

    private static String requestText() {
        List<ConversationMessage> messages = List.of(
                ConversationMessage.user("재고를 보여줘"),
                ConversationMessage.assistantWithToolCalls(List.of(ToolCall.builder().id("c1").name("LoadTools")
                        .arguments(Map.of("names", List.of("ExecuteSql"))).build())),
                ConversationMessage.toolResult("c1", "Loaded: ExecuteSql"));
        List<ToolDefinition> tools = List.of(ToolDefinition.builder().name("ExecuteSql").description("Runs one SELECT")
                .parameters(Map.of("type", "object", "properties", Map.of("sql", Map.of("type", "string"))))
                .build());
        ResponseFormatDto format = ResponseFormatDto.builder().name("answer").schema(Map.of("type", "object")).build();
        return GenerationRequestFormatter.format("당신은 오케스트레이터입니다.", messages, tools, "AUTO", format);
    }

    @Test
    void fieldNamesFitTheTextStoreColumn() {
        assertThat(GenerationInput.FIELDS).allSatisfy(f -> assertThat(f.length()).isLessThanOrEqualTo(FIELD_NAME_MAX));
    }

    @Test
    void anOldTextRecordIsReadBackAsTheSameMessages() {
        GenerationInput legacy = GenerationInput.fromLegacyText(requestText());

        assertThat(legacy.systemPrompt()).isEqualTo("당신은 오케스트레이터입니다.");
        assertThat(legacy.messages()).hasSize(3);
        assertThat(legacy.messages().get(0)).containsEntry("role", "user").containsEntry("content", "재고를 보여줘");
        assertThat(legacy.messages().get(2)).containsEntry("toolCallId", "c1");
        assertThat(legacy.toolNames()).containsExactly("ExecuteSql");
    }

    @Test
    void deltaCountsTheLeadingMessagesIdenticalToThePreviousCall() {
        GenerationInput before = new GenerationInput("S",
                List.of(Map.of("role", "user", "content", "a"), Map.of("role", "assistant", "content", "b")),
                List.of(Map.of("name", "LoadTools")), null, null);
        GenerationInput after = new GenerationInput("S",
                List.of(Map.of("role", "user", "content", "a"), Map.of("role", "assistant", "content", "b"),
                        Map.of("role", "tool", "content", "c")),
                List.of(Map.of("name", "LoadTools"), Map.of("name", "ExecuteSql")), null, null);

        GenerationView.Delta delta = new GenerationView(GenerationView.STRUCTURED, after, null, null)
                .deltaFrom(new GenerationView(GenerationView.STRUCTURED, before, null, null));

        assertThat(delta.reusedMessages()).isEqualTo(2);
        assertThat(delta.systemPromptSame()).isTrue();
        assertThat(delta.toolsAdded()).containsExactly("ExecuteSql");
        assertThat(delta.toolsRemoved()).isEmpty();
    }

    @Test
    void aRewrittenHistoryBreaksTheSharedPrefix() {
        GenerationInput before = new GenerationInput(null,
                List.of(Map.of("role", "user", "content", "a"), Map.of("role", "assistant", "content", "b")),
                List.of(), null, null);
        GenerationInput afterCompaction = new GenerationInput(null,
                List.of(Map.of("role", "user", "content", "[요약] a b"), Map.of("role", "assistant", "content", "c")),
                List.of(), null, null);

        GenerationView.Delta delta = new GenerationView(GenerationView.STRUCTURED, afterCompaction, null, null)
                .deltaFrom(new GenerationView(GenerationView.STRUCTURED, before, null, null));

        assertThat(delta.reusedMessages()).isZero();
    }
}
