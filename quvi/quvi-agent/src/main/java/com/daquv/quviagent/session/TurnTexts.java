package com.daquv.quviagent.session;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.store.AnswerBubbles;
import com.daquv.quviagent.store.SessionStore.StoredEntry;

/** 턴 하나의 기록에서 다른 대화의 모델에게 줄 글을 고른다 — 넘겨받은 것은 이미 읽는 사람에게 보이는 것뿐이다. */
final class TurnTexts {

    private static final Pattern DATA_RESPONSE = Pattern.compile("\\[\\[data_response:([^\\]]+)]]");

    private TurnTexts() {
    }

    /** 턴을 연 말. 없으면 null. */
    static Entry.UserMessage question(List<StoredEntry> turn) {
        return messages(turn).stream().filter(m -> !m.joined()).findFirst().orElse(null);
    }

    static List<Entry.UserMessage> joined(List<StoredEntry> turn) {
        return messages(turn).stream().filter(Entry.UserMessage::joined).toList();
    }

    private static List<Entry.UserMessage> messages(List<StoredEntry> turn) {
        return turn.stream().map(StoredEntry::entry).filter(Entry.UserMessage.class::isInstance)
                .map(Entry.UserMessage.class::cast).toList();
    }

    /**
     * 턴의 마지막 에이전트 말 — 카드로 서는 문장의 자리에는 그 문장을 넣는다. 턴이 기다리지 않고 물어 아직 답하지 않은 질문은 그 뒤에
     * 붙인다. 둘 다 없으면 null.
     */
    static String answer(List<StoredEntry> turn) {
        String last = null;
        List<String> parts = new ArrayList<>();
        for (StoredEntry e : turn) {
            if (e.entry() instanceof Entry.AgentMessage said && said.text() != null && !said.text().isBlank()) {
                last = said.text();
            } else if (e.entry() instanceof Entry.Question q && q.async() && q.answer() == null) {
                parts.add(q.prompt());
            }
        }
        if (last != null) {
            parts.add(0, filled(last, turn));
        }
        return parts.isEmpty() ? null : String.join("\n\n", parts);
    }

    /** 카드로 서는 문장의 자리에 그 문장을 넣고 말풍선을 나누는 표시를 뺀 글. */
    static String filled(String text, List<StoredEntry> turn) {
        Map<String, String> sentences = new HashMap<>();
        for (StoredEntry e : turn) {
            if (e.entry() instanceof Entry.DataResponse card) {
                sentences.put(card.id(), card.text());
            }
        }
        return DATA_RESPONSE.matcher(AnswerBubbles.joined(text)).replaceAll(m -> Matcher.quoteReplacement(
                Optional.ofNullable(sentences.get(m.group(1))).orElse("")));
    }

    /**
     * 도는 턴이 지금 하는 일 — 계획에서 하고 있는 줄, 없으면 돌고 있는 맨 위 도구 가운데 가장 나중 것의 이름. 모르면 null.
     *
     * @param now {@link com.daquv.quviagent.store.SessionStore#turnNow}
     */
    static String doing(List<StoredEntry> now) {
        String tool = null;
        String todo = null;
        for (StoredEntry e : now) {
            if (e.entry() instanceof Entry.Plan plan) {
                todo = plan.todos().stream().filter(t -> "in_progress".equals(t.status())).findFirst()
                        .map(Entry.Todo::content).orElse(null);
            } else if (e.entry() instanceof Entry.ToolCall call && call.parentId() == null) {
                tool = "running".equals(call.state()) ? call.name() : null;
            }
        }
        return todo != null ? todo : tool;
    }

    static String clip(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        // 대리 쌍의 가운데를 자르면 깨진 글자가 남는다.
        int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
        return text.substring(0, end);
    }

    /** 한 줄로 펴서 자른다 — 잘렸으면 끝에 {@code …}. */
    static String line(String text, int max) {
        if (text == null) {
            return null;
        }
        String flat = text.strip().replaceAll("\\s+", " ");
        return flat.length() <= max ? flat : clip(flat, max - 1) + "…";
    }
}
