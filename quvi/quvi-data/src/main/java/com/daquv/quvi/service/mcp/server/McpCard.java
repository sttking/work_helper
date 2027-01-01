package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * 사람에게 물을 카드 하나 — 하는 일 한 문장, 바뀌는 것의 표, 함께 읽을 것. 같은 내용이 두 모양으로 나간다: 표를 그리는 client 는
 * {@link #json} 을, 못 그리는 client 는 {@link #message} 만 보고도 정할 수 있다.
 *
 * <p>계약: {@link #message} 는 {@link #json} 에 있는 것을 하나도 빼지 않는다 — 어느 client 에서 눌러도 같은 것을 보고 누른다.
 */
final class McpCard {

    /** elicitation 의 {@code _meta} 에서 카드의 자리. */
    static final String META = "com.daquv.quring/card";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final UiLanguage language;
    private final ObjectNode card;

    private McpCard(UiLanguage language, ObjectNode card) {
        this.language = language;
        this.card = card;
    }

    static McpCard of(McpPersonDecision.Words w, String lead) {
        return new McpCard(w.language(), MAPPER.createObjectNode().put("lead", lead));
    }

    /** 서명한 state 에 실어 둔 카드 — 다시 물을 때 처음 보인 그대로다. */
    static McpCard read(UiLanguage language, JsonNode saved) {
        return new McpCard(language, saved instanceof ObjectNode there ? there.deepCopy() : MAPPER.createObjectNode());
    }

    UiLanguage language() {
        return language;
    }

    ObjectNode json() {
        return card;
    }

    McpCard say(String sentence) {
        if (sentence != null && !sentence.isBlank()) {
            card.withArray("says").add(sentence);
        }
        return this;
    }

    /** 누르기 전에 읽어야 하는 것 — 접히지 않는다. */
    McpCard warn(String sentence) {
        if (sentence != null && !sentence.isBlank()) {
            card.put("warning", card.hasNonNull("warning") ? card.path("warning").asText() + " " + sentence : sentence);
        }
        return this;
    }

    /** 표 한 줄 — 이름은 {@code item.<item>} 이 말한다. */
    McpCard change(String item, Object from, Object to) {
        return row(ConfirmRequiredData.Change.named(item, Said.of("item." + item), from, to, language));
    }

    McpCard change(Said name, Object from, Object to) {
        return row(ConfirmRequiredData.Change.named(name.english(), name, from, to, language));
    }

    McpCard row(ConfirmRequiredData.Change change) {
        return row(MAPPER.valueToTree(change));
    }

    /** 도구 결과에 실린 {@code changes} 한 줄 — 사람의 말은 도구가 이미 골랐다. 말이 없는 줄은 저장된 그대로 선다. */
    McpCard row(JsonNode change) {
        ObjectNode row = card.withArray("rows").addObject();
        if (change.path("shown") instanceof ObjectNode shown) {
            row.setAll(shown.deepCopy());
        } else {
            row.put("name", change.path("target").asText()).put("from", change.path("from").asText())
                    .put("to", change.path("to").asText());
        }
        row.put("target", change.path("target").asText());
        if (change.path("kept").asBoolean(false)) {
            row.put("kept", true);
        }
        return this;
    }

    /** 바뀌는 칸은 아니지만 알고 눌러야 하는 것 한 줄. */
    McpCard line(String name, String value) {
        return value == null || value.isBlank() ? this : list(name, List.of(value));
    }

    McpCard list(String name, List<String> items) {
        if (!items.isEmpty()) {
            ArrayNode there = card.withArray("sections").addObject().put("name", name).putArray("items");
            items.forEach(there::add);
        }
        return this;
    }

    /** 줄바꿈까지 그대로 보일 글 — SQL, Issue 본문. */
    McpCard text(String name, String text) {
        if (text != null && !text.isBlank()) {
            card.withArray("sections").addObject().put("name", name).put("text", text);
        }
        return this;
    }

    /** 표를 그리지 못하는 client 의 사람이 읽는 글. */
    String message() {
        StringBuilder sb = new StringBuilder(card.path("lead").asText(""));
        card.path("says").forEach(s -> sb.append('\n').append(s.asText()));
        if (card.hasNonNull("warning")) {
            sb.append("\n\n").append(word("card.warning")).append(": ").append(card.path("warning").asText());
        }
        rows(sb, "card.changes", false);
        for (JsonNode section : card.path("sections")) {
            sb.append("\n\n").append(section.path("name").asText()).append(':');
            JsonNode items = section.path("items");
            if (section.has("text")) {
                sb.append('\n').append(section.path("text").asText());
            } else if (items.size() == 1) {
                sb.append(' ').append(items.path(0).asText());
            } else {
                items.forEach(i -> sb.append("\n- ").append(i.asText()));
            }
        }
        rows(sb, "card.kept", true);
        return sb.toString();
    }

    private void rows(StringBuilder sb, String title, boolean kept) {
        boolean first = true;
        for (JsonNode row : card.path("rows")) {
            if (row.path("kept").asBoolean(false) != kept) {
                continue;
            }
            if (first) {
                sb.append("\n\n").append(word(title)).append(':');
                first = false;
            }
            sb.append("\n- ").append(row.path("name").asText()).append(": ");
            if (!kept) {
                sb.append(value(row, "from", "rawFrom")).append(" → ");
            }
            sb.append(value(row, "to", "rawTo"));
        }
    }

    // JSON 한 덩어리는 말이 그 안의 값을 모두 읽어 준다 — 덧붙이면 줄마다 두 번 읽게 된다.
    private static String value(JsonNode row, String said, String raw) {
        String stored = row.path(raw).asText("");
        return row.path(said).asText() + (stored.isEmpty() || stored.startsWith("{") || stored.startsWith("[") ? ""
                : " (" + stored + ")");
    }

    private String word(String key) {
        return Said.of(key).in(language);
    }
}
