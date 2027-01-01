package com.daquv.quvi.service.decision;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

import com.daquv.quvi.dto.nl2sql.ConversationSeed;
import com.daquv.quvi.dto.nl2sql.TurnConversation;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.util.Hashes;

/**
 * 한 turn 에서 Decision Node 의 Decision Head 가 잇는 대화 — 앞 turn 들이 판정에 보낸 user 메시지와 고른 답을 보낸 그대로 앞에 둔다.
 * 다시 만들지 않으므로 이번 판정의 prompt 가 앞 turn 의 prompt 를 앞머리로 품고, 같은 대화의 cache 키로 보내 prefix cache 가 turn 을
 * 넘어 이어진다. 되물음으로 재개한 turn 은 기다리기 전의 교환 뒤에 이어, 되물음 답을 질문 자리에 둔 prompt 를 붙인다. turn 이 끝나면
 * 이 turn 의 교환을 남겨 다음 turn 이 잇는다.
 *
 * <p>thread-safe — 한 turn 이 여러 곳에서 판정한다(Expression Linking 은 SQL agent prompt 와 GetTableSchema 마다).
 */
public final class DecisionConversation {

    private final ConversationSeed seed;
    private final String cacheKey;
    private final Map<String, Map<String, Double>> judged = new HashMap<>();
    // 이번 판정이 잇는 앞머리 — 앞 turn 들, 재개했으면 그 뒤에 기다리기 전의 교환까지
    private List<ConversationMessage> base;
    private String clarifying;
    // 재개한 turn 이 처음 남긴 교환의 user 메시지 — 이 turn 의 것이 그 자리부터다
    private ConversationMessage resumedFrom;
    private Exchange kept;

    /** 이 turn 이 남길 교환 — 판정에 앞머리로 보낸 대화와, 그 뒤의 user 메시지·고른 답. */
    private record Exchange(List<ConversationMessage> head, ConversationMessage user, ConversationMessage answer, int candidates) {
    }

    private DecisionConversation(ConversationSeed seed, String cacheKey) {
        this.seed = seed;
        this.cacheKey = cacheKey;
        this.base = seed.messages();
    }

    /** 앞 turn 이 없는 대화 — sessionless 호출과 Training Run. 요청마다 cache 를 가른다. */
    public static DecisionConversation alone() {
        return new DecisionConversation(new ConversationSeed(List.of(), null, null), null);
    }

    /** 앞 turn 들의 교환을 앞머리로 둔 학습용 대화 — 남기지 않고, 요청마다 cache 를 가른다. */
    public static DecisionConversation replaying(List<ConversationMessage> earlier) {
        return new DecisionConversation(new ConversationSeed(earlier == null ? List.of() : earlier, null, null), null);
    }

    /**
     * @param seed     앞 turn 들의 교환 — 저장된 대화를 그대로 이은 것. null 이면 앞 turn 이 없다
     * @param cacheKey 같은 대화의 요청이 같은 cache 를 쓰게 하는 키(provider 로 나가는 hash 값). null 이면 요청마다 가른다
     */
    public static DecisionConversation of(ConversationSeed seed, String cacheKey) {
        return new DecisionConversation(seed == null ? new ConversationSeed(List.of(), null, null) : seed, cacheKey);
    }

    /** 저장된 교환의 text_store 칸 — node 마다 따로 잇는다(앞머리의 system 이 다르다). */
    public static String storeField(NodeType node) {
        return switch (node) {
            case SCHEMA_LINKING -> "schemaLinkingHeadConversation";
            case EXPRESSION_LINKING -> "expressionLinkingConversation";
            case ANALYSIS_INTENT -> "analysisIntentConversation";
            default -> throw new IllegalArgumentException("대화를 잇는 Decision Node 가 아닙니다: " + node);
        };
    }

    /** 그 node 의 head 가 앞 turn 들의 교환을 잇는가. */
    public static boolean continues(NodeType node) {
        return node == NodeType.SCHEMA_LINKING || node == NodeType.EXPRESSION_LINKING
                || node == NodeType.ANALYSIS_INTENT;
    }

    public String cacheKey() {
        return cacheKey;
    }

    /**
     * 되물음 답을 받아 재개한다 — 기다리기 전에 남긴 교환을 앞머리에 붙이고, 이후 판정은 질문 자리에 {@code answer} 를 둔다. 기다리기 전에
     * 판정하지 않았으면 이을 교환이 없어 그대로다: 재개한 판정은 질문에 되물음을 합친 글로 앞 turn 들 뒤에 선다.
     */
    public synchronized void resumeAfter(String answer) {
        if (answer == null || answer.isBlank()) {
            return;
        }
        if (kept == null) {
            // 앞 재개 뒤로 판정하지 못한 채 다시 기다렸다 — 이을 교환이 없으니 두 답을 함께 질문 자리에 둔다
            if (clarifying != null) {
                clarifying = clarifying + "\n" + answer;
            }
            return;
        }
        if (resumedFrom == null) {
            resumedFrom = kept.user();
        }
        List<ConversationMessage> continued = new ArrayList<>(kept.head());
        continued.add(kept.user());
        continued.add(kept.answer());
        base = List.copyOf(continued);
        clarifying = answer;
        kept = null;
        judged.clear();
    }

    /** 이번 판정의 질문 자리 — 재개해 기다리기 전의 교환을 이었으면 되물음 답, 아니면 {@code asked}. */
    public synchronized String question(String asked) {
        return clarifying != null ? clarifying : asked;
    }

    /**
     * 이번 판정에 앞머리로 보낼 대화 — 다 실은 prompt 가 {@code maxChars} 안이면 그대로(같은 인스턴스), 넘으면 가장 오래된 교환부터 덜어
     * 낸다. 덜어 낸 앞머리는 이 turn 이 대화 전체로 남겨, 다음 turn 부터 다시 그 앞머리로 잇는다.
     *
     * @param length 앞머리 → 그것을 실어 모델 형식대로 그린 prompt 의 글자 수
     * @return 앞 교환을 다 덜어도 넘으면 null
     */
    public List<ConversationMessage> headFitting(ToIntFunction<List<ConversationMessage>> length, int maxChars) {
        List<ConversationMessage> head;
        synchronized (this) {
            head = base;
        }
        int from = 0;
        while (true) {
            List<ConversationMessage> candidate = from == 0 ? head : List.copyOf(head.subList(from, head.size()));
            if (length.applyAsInt(candidate) <= maxChars) {
                return candidate;
            }
            if (from >= head.size()) {
                return null;
            }
            // 교환은 user·assistant 둘씩이다 — 하나만 덜면 assistant 로 시작하는 앞머리가 된다
            from = Math.min(head.size(), from + 2);
        }
    }

    /** 이 turn 에 같은 글로 이미 판정했으면 그 확률 — 같은 글을 다시 보내면 답 자리까지 cache 가 주어 읽을 수 없다. */
    public synchronized Map<String, Double> judgedBefore(String prompt) {
        return judged.get(Hashes.sha256Hex(prompt));
    }

    /**
     * 판정 하나를 이 turn 의 교환으로 둔다 — 후보가 가장 많은 판정 하나만 남는다(같은 수면 먼저 것). 운영 표본은 이것이 참을 돌려준
     * 판정의 것을 남겨야 한다: 학습이 그 표본을 이 교환의 앞머리 뒤에 그린다.
     *
     * @param head   판정에 보낸 앞머리 — {@link #headFitting} 이 돌려준 것 그대로
     * @param user   판정에 보낸 user 메시지(답 자리까지)
     * @param answer 고른 답 — 답 자리 뒤에 이어지는 글
     * @return 이 판정이 이 turn 의 교환이 되었다
     */
    public synchronized boolean judged(String prompt, Map<String, Double> probabilities, List<ConversationMessage> head,
                                       String user, String answer, int candidates) {
        if (prompt != null) {
            judged.put(Hashes.sha256Hex(prompt), probabilities);
        }
        if (kept != null && candidates <= kept.candidates()) {
            return false;
        }
        kept = new Exchange(head, ConversationMessage.user(user), ConversationMessage.assistant(answer), candidates);
        return true;
    }

    /**
     * 끝난 turn 이 남길 대화 — 받은 앞 turn 들 그대로 시작했으면 이 turn 의 교환만(앞 turn 에 잇는다), 덜어 냈으면 전체. 재개한 turn
     * 은 기다리기 전의 교환과 재개한 뒤의 교환이 함께 남고, 재개한 뒤 판정하지 못했으면 기다리기 전의 교환까지 남는다. 판정하지 않은
     * turn 이면 null(다음 turn 은 그 앞의 교환에 잇는다).
     */
    public synchronized TurnConversation endOfTurn() {
        List<ConversationMessage> conversation;
        if (kept != null) {
            conversation = new ArrayList<>(kept.head());
            conversation.add(kept.user());
            conversation.add(kept.answer());
        } else if (resumedFrom != null) {
            // 운영 표본은 기다리기 전 판정의 것 그대로다 — 그 교환을 마지막 둘로 남겨야 학습이 표본을 보낸 앞머리 뒤에 그린다
            conversation = base;
        } else {
            return null;
        }
        return TurnConversation.endOf(conversation, seed.messages(), seed.continues(), null,
                resumedFrom != null ? resumedFrom : kept.user());
    }
}
