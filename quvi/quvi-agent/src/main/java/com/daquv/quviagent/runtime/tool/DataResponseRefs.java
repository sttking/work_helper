package com.daquv.quviagent.runtime.tool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 답 글 속 {@code [[data_response:dr_1]]} 자리 — 값을 채운 문장(card)이 서야 할 곳을 가리킨다. quvi-data 의 같은 이름 class 를 옮긴
 * 것이고 quring-web 이 같은 문법으로 글을 가르므로 셋은 함께 바꾼다.
 */
public final class DataResponseRefs {

    public static final String ID_KEY = "id";

    private static final String ID_PREFIX = "dr_";
    private static final String TOKEN_HEAD = "[[data_response:";
    private static final Pattern TOKEN = Pattern.compile("\\[\\[data_response:([A-Za-z0-9_-]+)]]");
    private static final Pattern SEQ = Pattern.compile(ID_PREFIX + "(\\d{1,9})");
    private static final Pattern PARAGRAPH_BREAK = Pattern.compile("(?:\\r?\\n){2,}");

    private DataResponseRefs() {
    }

    public static String idOf(int seq) {
        return ID_PREFIX + seq;
    }

    public static String tokenOf(String id) {
        return TOKEN_HEAD + id + "]]";
    }

    /**
     * 이 대화에서 아직 매기지 않은 다음 id — 앞 turn 들의 자리와 결과는 {@code earlier} 로 모델에게 다시 실린다. turn 마다 다시
     * 1 부터 매기면 앞 turn 의 card 를 가리킨 자리가 이번 turn 의 다른 card 를 연다.
     *
     * @param earlier 이번 turn 이 이어받은 앞 turn 들의 대화. 없으면 null
     */
    public static String nextId(List<LlmMessage> earlier, List<Map<String, Object>> cards) {
        int last = 0;
        if (earlier != null) {
            for (LlmMessage message : earlier) {
                String content = message.getContent();
                if (content == null || !content.contains(TOKEN_HEAD)) {
                    continue;
                }
                Matcher m = TOKEN.matcher(content);
                while (m.find()) {
                    last = Math.max(last, seqOf(m.group(1)));
                }
            }
        }
        for (String id : idsOf(cards)) {
            last = Math.max(last, seqOf(id));
        }
        return idOf(last + 1);
    }

    /**
     * 답이 가리켰는데 이번 turn 의 card 에 없는 id 를 앞 turn 이 만든 card 에서 찾아 {@code cards} 뒤에 붙인 목록. 앞 turn 의
     * 대화에 남은 것은 모델에게 돌려준 결과(문장과 id)뿐이라 붙인 card 에는 채운 조각·출처가 없다. 찾을 것이 없으면 {@code cards}
     * 그대로다.
     */
    public static List<Map<String, Object>> withEarlierCards(String text, List<Map<String, Object>> cards,
                                                             List<LlmMessage> earlier) {
        if (text == null || earlier == null || !text.contains(TOKEN_HEAD)) {
            return cards;
        }
        Set<String> known = idsOf(cards);
        Set<String> wanted = new LinkedHashSet<>();
        Matcher m = TOKEN.matcher(text);
        while (m.find()) {
            if (!known.contains(m.group(1))) {
                wanted.add(m.group(1));
            }
        }
        if (wanted.isEmpty()) {
            return cards;
        }
        Map<String, String> found = new HashMap<>();
        for (LlmMessage message : earlier) {
            if ("tool".equals(message.getRole())) {
                earlierCard(message.getContent(), wanted).ifPresent(card -> found.put(card.getKey(), card.getValue()));
            }
        }
        if (found.isEmpty()) {
            return cards;
        }
        List<Map<String, Object>> out = cards == null ? new ArrayList<>() : new ArrayList<>(cards);
        for (String id : wanted) {
            if (found.containsKey(id)) {
                Map<String, Object> card = new LinkedHashMap<>();
                card.put(ID_KEY, id);
                card.put("text", found.get(id));
                out.add(card);
            }
        }
        return out;
    }

    // 결과의 notice 가 그 id 의 자리를 일러 준 것만 card 결과로 본다 — 다른 도구 결과의 id 칸을 card 로 읽지 않는다.
    private static Optional<Map.Entry<String, String>> earlierCard(String content, Set<String> wanted) {
        if (content == null || !content.contains(TOKEN_HEAD)) {
            return Optional.empty();
        }
        try {
            JsonNode result = JsonMappers.DEFAULT.readTree(content);
            String id = result.path(ID_KEY).asText(null);
            String text = result.path("text").asText(null);
            if (id == null || !wanted.contains(id) || text == null || text.isBlank()
                    || !result.path("notice").asText("").contains(tokenOf(id))) {
                return Optional.empty();
            }
            return Optional.of(Map.entry(id, text));
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }

    private static int seqOf(String id) {
        Matcher m = SEQ.matcher(id);
        return m.matches() ? Integer.parseInt(m.group(1)) : 0;
    }

    /**
     * 화면에 나갈 답 글의 군더더기를 걷는다 — 모르는 id 의 자리, 같은 card 를 다시 가리킨 자리, card 문장을 되풀이한 단락(문장으로
     * 시작하는 단락은 그 앞부분만), 바로 앞 단락과 같은 단락. 숫자를 지우지는 않는다 — card 가 이미 보이는 같은 문장만 지운다.
     */
    public static String tidy(String text, List<Map<String, Object>> cards) {
        if (text == null || text.isBlank()) {
            return text;
        }
        Set<String> known = idsOf(cards);
        List<String> shown = shownTexts(cards);
        Set<String> placed = new HashSet<>();
        List<String> kept = new ArrayList<>();
        String previous = null;
        for (String paragraph : PARAGRAPH_BREAK.split(text.strip())) {
            String cleaned = stripTokens(paragraph, known, placed);
            if (!cleaned.contains("```")) {
                cleaned = withoutRestatedCard(cleaned, shown);
            }
            if (cleaned.isBlank()) {
                continue;
            }
            String norm = normalize(cleaned);
            // 코드 블록 안의 빈 줄이 단락 경계로 잘려도 같은 줄이 반복되는 코드를 지우지 않는다.
            if (norm.equals(previous) && !cleaned.contains("```")) {
                continue;
            }
            previous = norm;
            kept.add(cleaned.strip());
        }
        return String.join("\n\n", kept);
    }

    /**
     * 다음 turn history 에 남길 사람이 본 답 — card 문장을 가리킨 자리에 끼우고, 가리키지 않은 card 는 답보다 먼저 둔다.
     */
    public static String resolve(String text, List<Map<String, Object>> cards) {
        Map<String, String> byId = new LinkedHashMap<>();
        List<String> unplaced = new ArrayList<>();
        if (cards != null) {
            for (Map<String, Object> card : cards) {
                String cardText = cardText(card);
                if (cardText == null) {
                    continue;
                }
                Object id = card.get(ID_KEY);
                if (id != null) {
                    byId.put(id.toString(), cardText);
                } else {
                    unplaced.add(cardText);
                }
            }
        }
        Set<String> placed = new HashSet<>();
        String body = text == null ? "" : TOKEN.matcher(text).replaceAll(match -> {
            String id = match.group(1);
            String cardText = byId.get(id);
            return cardText != null && placed.add(id) ? Matcher.quoteReplacement(cardText) : "";
        });
        byId.forEach((id, cardText) -> {
            if (!placed.contains(id)) {
                unplaced.add(cardText);
            }
        });
        // 가리키지 않은 card 는 화면과 같이 답보다 앞이다.
        List<String> shown = new ArrayList<>(unplaced);
        if (!body.isBlank()) {
            shown.add(body.strip());
        }
        return shown.isEmpty() ? text : String.join("\n\n", shown);
    }

    private static String stripTokens(String paragraph, Set<String> known, Set<String> placed) {
        return TOKEN.matcher(paragraph).replaceAll(match -> {
            String id = match.group(1);
            return known.contains(id) && placed.add(id) ? Matcher.quoteReplacement(match.group()) : "";
        });
    }

    private static String withoutRestatedCard(String paragraph, List<String> shown) {
        String stripped = paragraph.strip();
        for (String card : shown) {
            if (normalize(stripped).equals(normalize(card))) {
                return "";
            }
            if (stripped.startsWith(card)) {
                return stripped.substring(card.length()).strip();
            }
        }
        return paragraph;
    }

    private static Set<String> idsOf(List<Map<String, Object>> cards) {
        Set<String> ids = new HashSet<>();
        if (cards != null) {
            for (Map<String, Object> card : cards) {
                if (card.get(ID_KEY) != null) {
                    ids.add(card.get(ID_KEY).toString());
                }
            }
        }
        return ids;
    }

    private static List<String> shownTexts(List<Map<String, Object>> cards) {
        List<String> shown = new ArrayList<>();
        if (cards != null) {
            for (Map<String, Object> card : cards) {
                String cardText = cardText(card);
                if (cardText != null) {
                    shown.add(cardText);
                }
            }
        }
        return shown;
    }

    private static String cardText(Map<String, Object> card) {
        Object text = card.get("text");
        return text == null || text.toString().isBlank() ? null : text.toString().strip();
    }

    private static String normalize(String s) {
        return s.strip().replaceAll("\\s+", " ");
    }
}
