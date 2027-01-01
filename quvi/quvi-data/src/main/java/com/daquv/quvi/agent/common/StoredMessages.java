package com.daquv.quvi.agent.common;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 대화({@link ConversationMessage} 목록)를 저장하는 글 모양 — 다음 turn 이 꺼내 보낸 그대로 잇는다.
 *
 * <p>{@code parts}(다형 MessageContent, 왕복 불가)는 남지 않는다. 저장분에 든 provider 원본 칸은 읽을 때 버린다.
 */
public final class StoredMessages {

    private static final TypeReference<List<StoredMessage>> LIST = new TypeReference<>() {};
    // 옛 글에 지금 없는 키가 있어도 읽는다 — 한 칸이 늘거나 줄었다고 대화 전체를 잃지 않는다.
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT.copy()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private StoredMessages() {
    }

    public static String serialize(List<ConversationMessage> messages) throws IOException {
        return MAPPER.writeValueAsString(toStored(messages));
    }

    /** blank 면 빈 목록. */
    public static List<ConversationMessage> deserialize(String json) throws IOException {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        return fromStored(MAPPER.readValue(json, LIST));
    }

    public static JsonNode toTree(List<ConversationMessage> messages) {
        return MAPPER.valueToTree(toStored(messages));
    }

    public static List<ConversationMessage> fromTree(JsonNode node) throws IOException {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return new ArrayList<>();
        }
        return fromStored(MAPPER.readerFor(LIST).readValue(node));
    }

    private static List<StoredMessage> toStored(List<ConversationMessage> messages) {
        List<StoredMessage> stored = new ArrayList<>(messages == null ? 0 : messages.size());
        if (messages != null) {
            for (ConversationMessage m : messages) {
                stored.add(StoredMessage.from(m));
            }
        }
        return stored;
    }

    private static List<ConversationMessage> fromStored(List<StoredMessage> stored) {
        List<ConversationMessage> out = new ArrayList<>(stored.size());
        for (StoredMessage s : stored) {
            out.add(s.toConversationMessage());
        }
        return out;
    }

    record StoredMessage(String role, String content, List<ToolCall> toolCalls,
                         String toolCallId, String thinking, String thinkingSignature, String reasoningField,
                         List<Map<String, Object>> reasoningDetails,
                         @JsonInclude(JsonInclude.Include.NON_NULL) List<String> redactedThinking) {
        static StoredMessage from(ConversationMessage m) {
            return new StoredMessage(m.getRole(), m.getContent(), m.getToolCalls(),
                    m.getToolCallId(), m.getThinking(), m.getThinkingSignature(), m.getReasoningField(),
                    m.getReasoningDetails(), m.getRedactedThinking());
        }

        ConversationMessage toConversationMessage() {
            return ConversationMessage.builder()
                    .role(role).content(content).toolCalls(toolCalls)
                    .toolCallId(toolCallId).thinking(thinking).thinkingSignature(thinkingSignature)
                    .reasoningField(reasoningField).reasoningDetails(reasoningDetails)
                    .redactedThinking(redactedThinking)
                    .build();
        }
    }
}
