package com.daquv.quvi.dto.nl2sql;

import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.daquv.quvi.agent.common.StoredMessages;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 한 turn 이 끝났을 때 agent 가 들고 있던 대화 — 같은 대화의 다음 turn 이 꺼내 보낸 그대로 잇는다. 다시 만들지 않으므로
 * 다음 turn 의 요청이 이 turn 의 요청을 앞머리로 품고, provider prompt cache 가 turn 을 넘어 이어진다.
 *
 * <p>{@code continues} 가 있으면 {@code messages} 는 그 turn 의 대화(를 이 agent 가 seed 로 다듬은 것) 뒤에 이 turn 이
 * 붙인 것뿐이고, 없으면 대화 전체다 — 이 turn 에 압축했거나, 저장된 대화만으로 seed 하지 못한 turn. 매 turn 전체를 쓰지
 * 않는 것은 저장량이 turn 수의 제곱으로 늘기 때문이다.
 *
 * @param lastInputTokens turn 의 마지막 LLM 호출이 실측한 입력 토큰 — 다음 turn 이 시작 전 압축을 정한다. 없으면 null
 * @param ownFrom         {@code messages} 에서 이 turn 이 쓴 첫 메시지의 자리. 그 앞은 이 turn 이 받은 앞머리(압축·재생)라 이
 *                        turn 의 실행 기록과 짝지어지지 않는다. {@code continues} 가 있으면 0
 * @param headSources     앞머리의 결과 메시지 자리 → 그 결과를 낸 turn 의 workflowId. 다음 turn 이 그 turn 의 결과 항목으로
 *                        지금의 Masking 을 다시 건다. 자리가 없는 결과(옛 저장분·압축 요약)는 출처를 모른다
 */
public record TurnConversation(String continues, List<ConversationMessage> messages, Integer lastInputTokens, int ownFrom,
                               Map<Integer, String> headSources) {

    public TurnConversation {
        headSources = headSources == null ? Map.of() : Map.copyOf(headSources);
    }

    public TurnConversation(String continues, List<ConversationMessage> messages, Integer lastInputTokens) {
        this(continues, messages, lastInputTokens, 0, Map.of());
    }

    public TurnConversation(String continues, List<ConversationMessage> messages, Integer lastInputTokens, int ownFrom) {
        this(continues, messages, lastInputTokens, ownFrom, Map.of());
    }

    public static TurnConversation endOf(List<ConversationMessage> conversation, List<ConversationMessage> seeded, String seededFrom,
                                         Integer lastInputTokens, ConversationMessage ownStart) {
        return endOf(conversation, seeded, Map.of(), seededFrom, lastInputTokens, ownStart);
    }

    /**
     * 끝난 turn 의 대화 — 받은 앞머리({@code seeded}, 원소의 동일성으로 견준다) 그대로 시작하면 그 뒤에 붙인 것만, 아니면
     * (압축했거나 저장된 대화로 시작하지 않았다) 전체.
     *
     * @param seededSources {@code seeded} 의 결과 메시지 자리 → 출처 workflowId — 앞머리에 그대로 남은 메시지의 것만 옮긴다
     * @param seededFrom    {@code seeded} 가 곧 그 turn 이 끝났을 때의 대화인 workflowId. 아니면 null
     * @param ownStart      이 turn 이 쓴 첫 메시지. 모르면 null — 전체를 이 turn 의 것으로 본다
     */
    public static TurnConversation endOf(List<ConversationMessage> conversation, List<ConversationMessage> seeded,
                                         Map<Integer, String> seededSources, String seededFrom,
                                         Integer lastInputTokens, ConversationMessage ownStart) {
        if (conversation == null) {
            return null;
        }
        if (seededFrom != null && startsWith(conversation, seeded)) {
            return new TurnConversation(seededFrom,
                    List.copyOf(conversation.subList(seeded.size(), conversation.size())), lastInputTokens, 0);
        }
        int own = 0;
        for (int i = 0; ownStart != null && i < conversation.size(); i++) {
            if (conversation.get(i) == ownStart) {
                own = i;
                break;
            }
        }
        // 압축으로 접힌 앞머리는 새 메시지라 동일성이 어긋나 출처가 따라가지 않는다 — 요약에는 결과 행이 없다.
        Map<Integer, String> sources = new TreeMap<>();
        if (seeded != null && seededSources != null) {
            for (Map.Entry<Integer, String> e : seededSources.entrySet()) {
                int at = e.getKey();
                if (at < own && at < seeded.size() && conversation.get(at) == seeded.get(at)) {
                    sources.put(at, e.getValue());
                }
            }
        }
        return new TurnConversation(null, List.copyOf(conversation), lastInputTokens, own, sources);
    }

    private static boolean startsWith(List<ConversationMessage> conversation, List<ConversationMessage> head) {
        if (head == null || conversation.size() < head.size()) {
            return false;
        }
        for (int i = 0; i < head.size(); i++) {
            if (conversation.get(i) != head.get(i)) {
                return false;
            }
        }
        return true;
    }

    public String toJson() throws IOException {
        ObjectNode root = JsonMappers.DEFAULT.createObjectNode();
        root.put("continues", continues);
        if (lastInputTokens != null) {
            root.put("lastInputTokens", lastInputTokens);
        }
        if (ownFrom > 0) {
            root.put("ownFrom", ownFrom);
        }
        if (!headSources.isEmpty()) {
            ObjectNode sources = root.putObject("headSources");
            new TreeMap<>(headSources).forEach((at, workflowId) -> sources.put(String.valueOf(at), workflowId));
        }
        root.set("messages", StoredMessages.toTree(messages));
        return JsonMappers.DEFAULT.writeValueAsString(root);
    }

    /** blank 면 null. */
    public static TurnConversation fromJson(String json) throws IOException {
        if (json == null || json.isBlank()) {
            return null;
        }
        JsonNode root = JsonMappers.DEFAULT.readTree(json);
        JsonNode continues = root.path("continues");
        JsonNode tokens = root.path("lastInputTokens");
        Map<Integer, String> sources = new TreeMap<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = root.path("headSources").fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            if (e.getValue().isTextual()) {
                try {
                    sources.put(Integer.parseInt(e.getKey()), e.getValue().asText());
                } catch (NumberFormatException ignored) {
                    // 자리가 아닌 키는 출처를 모르는 것과 같다 — 그 결과는 행 없이 실린다.
                }
            }
        }
        return new TurnConversation(continues.isTextual() ? continues.asText() : null,
                StoredMessages.fromTree(root.path("messages")),
                tokens.isNumber() ? tokens.asInt() : null,
                root.path("ownFrom").asInt(0), sources);
    }
}
