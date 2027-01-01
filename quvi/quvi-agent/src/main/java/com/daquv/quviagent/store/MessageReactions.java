package com.daquv.quviagent.store;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 메시지 공감 기본 6종과 반응 묶기. */
public final class MessageReactions {

    // 저장하고 주고받는 것은 이름이다 — 그림 문자는 DB 의 collation 에 따라 서로 같다고 비교되고, 4바이트 글자를 담지 못하는 DB 도 있다.
    private static final Map<String, String> GLYPHS = new LinkedHashMap<>();

    static {
        GLYPHS.put("heart", "❤️");
        GLYPHS.put("check", "✅");
        GLYPHS.put("thumbsup", "👍");
        GLYPHS.put("smile", "😄");
        GLYPHS.put("cry", "😢");
        GLYPHS.put("fire", "🔥");
    }

    public static final List<String> ALLOWED = List.copyOf(GLYPHS.keySet());

    private MessageReactions() {
    }

    public static boolean isAllowed(String emoji) {
        return emoji != null && ALLOWED.contains(emoji);
    }

    /** 사람에게 보일 그림 문자 — 모르는 이름은 그대로 돌려준다. */
    public static String glyph(String emoji) {
        return GLYPHS.getOrDefault(emoji, emoji);
    }

    public record ReactionItem(String emoji, List<String> userIds, boolean mine) {
    }

    /** 한 말의 반응 줄을 처음 달린 이모지 차례대로 묶는다. */
    public static List<ReactionItem> group(List<QuringMessageReaction> rows, String viewer) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<String, List<String>> byEmoji = new LinkedHashMap<>();
        for (QuringMessageReaction row : rows) {
            byEmoji.computeIfAbsent(row.getEmoji(), k -> new ArrayList<>()).add(row.getUserId());
        }
        List<ReactionItem> out = new ArrayList<>(byEmoji.size());
        for (Map.Entry<String, List<String>> entry : byEmoji.entrySet()) {
            List<String> users = List.copyOf(entry.getValue());
            out.add(new ReactionItem(entry.getKey(), users, viewer != null && users.contains(viewer)));
        }
        return out;
    }

    /** 여러 말의 반응 줄을 entryId 별로 묶는다. */
    public static Map<String, List<ReactionItem>> groupByEntry(List<QuringMessageReaction> rows, String viewer) {
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        Map<String, List<QuringMessageReaction>> byEntry = new LinkedHashMap<>();
        for (QuringMessageReaction row : rows) {
            byEntry.computeIfAbsent(row.getEntryId(), k -> new ArrayList<>()).add(row);
        }
        Map<String, List<ReactionItem>> out = new LinkedHashMap<>(byEntry.size());
        for (Map.Entry<String, List<QuringMessageReaction>> entry : byEntry.entrySet()) {
            out.put(entry.getKey(), group(entry.getValue(), viewer));
        }
        return out;
    }
}
