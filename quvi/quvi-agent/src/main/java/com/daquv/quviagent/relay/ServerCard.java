package com.daquv.quviagent.relay;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 서버가 물음의 {@code _meta} 에 실은 카드 — 하는 일 한 문장, 바뀌는 것의 표, 함께 읽을 것. 말은 서버가 그 사람의 화면 언어로 골랐다.
 *
 * @param lines    첫 줄은 누르면 되는 일, 뒤는 함께 읽을 줄
 * @param sections 표 밖의 것 — 목록이나 글 그대로
 */
public record ServerCard(List<String> lines, List<ConfirmCard.Change> changes, String warning,
                         List<Entry.Confirmation.Section> sections) {

    // 이보다 크면 서버의 글로 묻는다 — 카드와 글은 같은 내용이다.
    private static final int MAX_CHARS = 400_000;

    /** @return 카드가 아니면 null — 그때는 서버의 글이 카드다. 모르는 꼴이 섞이면 표를 반만 그리지 않고 통째로 버린다 */
    public static ServerCard of(JsonNode card) {
        if (card == null || !card.isObject() || card.toString().length() > MAX_CHARS
                || card.path("lead").asText("").isBlank()) {
            return null;
        }
        List<String> lines = new ArrayList<>(List.of(card.path("lead").asText()));
        card.path("says").forEach(s -> lines.add(s.asText()));
        List<ConfirmCard.Change> changes = new ArrayList<>();
        for (JsonNode row : card.path("rows")) {
            if (!row.path("name").isTextual() || !row.path("from").isTextual() || !row.path("to").isTextual()) {
                return null;
            }
            String rawFrom = textOf(row, "rawFrom");
            String rawTo = textOf(row, "rawTo");
            Entry.Confirmation.Shown shown = new Entry.Confirmation.Shown(row.path("name").asText(), row.path("from").asText(),
                    row.path("to").asText(), rawFrom, rawTo);
            changes.add(new ConfirmCard.Change(row.path("target").asText(shown.name()), rawFrom == null ? shown.from() : rawFrom,
                    rawTo == null ? shown.to() : rawTo, null, null, shown, row.path("kept").asBoolean(false)));
        }
        List<Entry.Confirmation.Section> sections = new ArrayList<>();
        for (JsonNode section : card.path("sections")) {
            List<String> items = new ArrayList<>();
            section.path("items").forEach(i -> items.add(i.asText()));
            String text = textOf(section, "text");
            if (!section.path("name").isTextual() || items.isEmpty() && text == null) {
                return null;
            }
            sections.add(new Entry.Confirmation.Section(section.path("name").asText(), items, text));
        }
        return new ServerCard(List.copyOf(lines), List.copyOf(changes), textOf(card, "warning"), List.copyOf(sections));
    }

    /** {@link #of} 가 읽는 꼴로. 이 꼴에 자리가 없는 것을 실은 카드면 null 이다 — 그때는 글로만 묻는다. */
    static JsonNode json(ConfirmCard card) {
        if (card.summary().isEmpty() || card.source() != null || !card.arguments().isEmpty()) {
            return null;
        }
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode().put("lead", card.summary().get(0));
        card.summary().stream().skip(1).forEach(out.withArray("says")::add);
        if (card.warning() != null) {
            out.put("warning", card.warning());
        }
        for (ConfirmCard.Change change : card.changes()) {
            ObjectNode row = out.withArray("rows").addObject().put("name", change.shown().name())
                    .put("from", change.shown().from()).put("to", change.shown().to()).put("target", change.target());
            if (change.shown().rawFrom() != null) {
                row.put("rawFrom", change.shown().rawFrom());
            }
            if (change.shown().rawTo() != null) {
                row.put("rawTo", change.shown().rawTo());
            }
            if (change.kept()) {
                row.put("kept", true);
            }
        }
        for (Entry.Confirmation.Section section : card.sections()) {
            ObjectNode there = out.withArray("sections").addObject().put("name", section.name());
            if (section.items().isEmpty()) {
                there.put("text", section.text());
            } else {
                ArrayNode items = there.putArray("items");
                section.items().forEach(items::add);
            }
        }
        return out;
    }

    private static String textOf(JsonNode there, String field) {
        return there.path(field).isTextual() ? there.path(field).asText() : null;
    }
}
