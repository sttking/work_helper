package com.daquv.quviagent.store;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Workflow 의 말·Node 본문의 글꼴(JSON). 모델이 받는 메시지는 provider 가 되돌려 받아야 하는 값(thinking·서명·reasoning)까지 그대로 담는다.
 *
 * <p>트랩: {@code parts}(멀티모달)는 담지 않는다 — 글이 {@code content} 에도 있다. provider 가 되돌려 받는 원본
 * ({@code rawProviderContent})은 {@link ProviderContent} 모양으로 {@code providerContent} 칸에 싣고 되살릴 때 되돌린다 — 빠지면
 * 되살린 대화의 gpt·gemini 턴이 보낸 것과 달라진다.
 */
final class MessageJson {

    private static final String PROVIDER_CONTENT = "providerContent";
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .addMixIn(LlmMessage.class, LlmMessageMixin.class);

    private abstract static class LlmMessageMixin {
        @JsonIgnore
        private List<LlmContent> parts;
        @JsonIgnore
        private Object rawProviderContent;
    }

    /** @param ack head 뒤에 서는 assistant 메시지 — 턴 경계의 압축만 있다. 그 전에 쓴 기록에는 없다(null) */
    record CompactionBody(LlmMessage head, int kept, LlmMessage ack) {

        CompactionBody(LlmMessage head, int kept) {
            this(head, kept, null);
        }
    }

    /**
     * Workflow 의 글로 남는 말 하나 — {@code role} 이 user 면 사람의 말, agent 면 에이전트의 답, system 이면 시스템의 말이다({@code text}
     * 는 그 까닭). voice 면 보이스와 나눈 말이고 글은 {@code lines} 에만 있다. {@code attachments} 는 이 칸이 생기기 전에 저장된 말에는 없다.
     * {@code spoken} 은 {@link Entry.UserMessage#spoken} 이다.
     */
    record SaidBody(String role, String id, String text, Boolean joined, String authorId,
                    List<Entry.Attached> attachments, String code, String source, String sessionId,
                    List<Entry.VoiceTalk.Line> lines, String spoken) {

        static final String USER = "user";
        static final String AGENT = "agent";
        static final String SYSTEM = "system";
        static final String VOICE = "voice";

        static SaidBody of(Entry.Message message) {
            if (message instanceof Entry.UserMessage m) {
                return new SaidBody(USER, m.id(), m.text(), m.joined() ? Boolean.TRUE : null, m.authorId(),
                        m.attachments().isEmpty() ? null : m.attachments(), null, null, null, null, m.spoken());
            }
            if (message instanceof Entry.SystemMessage m) {
                return new SaidBody(SYSTEM, m.id(), m.detail(), null, null, null, m.code(), m.source(), m.sessionId(),
                        null, null);
            }
            if (message instanceof Entry.VoiceTalk m) {
                return new SaidBody(VOICE, m.id(), null, null, m.authorId(), null, null, null, null, m.lines(), null);
            }
            Entry.AgentMessage m = (Entry.AgentMessage) message;
            return new SaidBody(AGENT, m.id(), m.text(), null, null, null, null, null, null, null, null);
        }

        Entry.Message toMessage() {
            if (SYSTEM.equals(role)) {
                return new Entry.SystemMessage(id, code, source, text, sessionId);
            }
            if (VOICE.equals(role)) {
                return new Entry.VoiceTalk(id, lines, authorId);
            }
            return USER.equals(role) ? new Entry.UserMessage(id, text, Boolean.TRUE.equals(joined), authorId,
                            attachments, spoken)
                    : new Entry.AgentMessage(id, text);
        }
    }

    private MessageJson() {
    }

    /** 스트림에 나가는 말·Node 나 모델 메시지 같은 값 하나를 글로. */
    static String write(Object value) {
        try {
            if (value instanceof LlmMessage message) {
                return MAPPER.writeValueAsString(withProviderContent(message));
            }
            if (value instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(LlmMessage.class::isInstance)) {
                List<JsonNode> nodes = new ArrayList<>(list.size());
                list.forEach(m -> nodes.add(withProviderContent((LlmMessage) m)));
                return MAPPER.writeValueAsString(nodes);
            }
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialize " + value.getClass().getSimpleName(), e);
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T read(String json, Class<T> type) {
        try {
            if (type == LlmMessage.class) {
                return (T) messageOf(MAPPER.readTree(json));
            }
            if (type == LlmMessage[].class) {
                JsonNode nodes = MAPPER.readTree(json);
                LlmMessage[] out = new LlmMessage[nodes.size()];
                for (int i = 0; i < out.length; i++) {
                    out[i] = messageOf(nodes.get(i));
                }
                return (T) out;
            }
            return MAPPER.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot read " + type.getSimpleName(), e);
        }
    }

    // provider 원본은 mixin 이 못 담는 transient 칸이라 글 옆에 따로 싣는다.
    private static JsonNode withProviderContent(LlmMessage message) {
        ObjectNode node = MAPPER.valueToTree(message);
        ProviderContent provider = ProviderContent.of(message.getRawProviderContent());
        if (provider != null) {
            node.set(PROVIDER_CONTENT, MAPPER.valueToTree(provider));
        }
        return node;
    }

    private static LlmMessage messageOf(JsonNode node) throws JsonProcessingException {
        ProviderContent provider = null;
        if (node instanceof ObjectNode object && object.has(PROVIDER_CONTENT)) {
            provider = MAPPER.treeToValue(object.remove(PROVIDER_CONTENT), ProviderContent.class);
        }
        LlmMessage message = MAPPER.treeToValue(node, LlmMessage.class);
        if (provider != null) {
            message.setRawProviderContent(provider.restore());
        }
        return message;
    }
}
