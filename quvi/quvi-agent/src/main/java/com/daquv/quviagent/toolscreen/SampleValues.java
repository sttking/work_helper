package com.daquv.quviagent.toolscreen;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/** 한 사람의 결과가 모두에게 쓰일 HTML 에 섞였는지 — 결과의 글자 값을 HTML 에서 찾는다. */
final class SampleValues {

    private static final int SHOWN = 3;
    private static final int SHOWN_CHARS = 40;
    // 짧은 영문 낱말은 HTML 의 태그·속성과 겹친다. 한글은 두 글자가 이미 이름이다.
    private static final int MIN_ASCII = 4;
    private static final int MIN_OTHER = 2;

    private SampleValues() {
    }

    static List<String> copiedInto(String html, JsonNode content, JsonNode structuredContent) {
        Set<String> values = new LinkedHashSet<>();
        Set<String> names = new HashSet<>();
        if (structuredContent != null) {
            collect(structuredContent, values, names);
        }
        for (JsonNode block : content) {
            if ("text".equals(block.path("type").asText())) {
                text(block.path("text").asText(), values, names);
            }
        }
        List<String> out = new ArrayList<>();
        for (String value : values) {
            if (!names.contains(value) && value.length() >= (ascii(value) ? MIN_ASCII : MIN_OTHER) && holds(html, value)) {
                out.add("'" + (value.length() <= SHOWN_CHARS ? value : value.substring(0, SHOWN_CHARS) + "…") + "'");
                if (out.size() == SHOWN) {
                    break;
                }
            }
        }
        return out;
    }

    private static void text(String text, Set<String> values, Set<String> names) {
        try {
            JsonNode read = JsonMappers.DEFAULT.readTree(text);
            if (read != null && read.isContainerNode()) {
                collect(read, values, names);
                return;
            }
        } catch (JsonProcessingException e) {
            // JSON 이 아닌 글이다 — 줄로 본다.
        }
        text.lines().map(String::strip).forEach(values::add);
    }

    private static void collect(JsonNode node, Set<String> values, Set<String> names) {
        if (node.isTextual()) {
            values.add(node.asText().strip());
        }
        node.fieldNames().forEachRemaining(names::add);
        node.forEach(child -> collect(child, values, names));
    }

    private static boolean ascii(String value) {
        return value.chars().allMatch(c -> c < 128);
    }

    // 영문 값은 낱말로 서 있을 때만 — 'open' 이 'opener' 에서 걸리지 않게. 한글은 조사가 붙으므로 경계를 보지 않는다.
    private static boolean holds(String html, String value) {
        boolean bounded = ascii(value);
        for (int at = html.indexOf(value); at >= 0; at = html.indexOf(value, at + 1)) {
            if (!bounded || !wordAt(html, at - 1) && !wordAt(html, at + value.length())) {
                return true;
            }
        }
        return false;
    }

    private static boolean wordAt(String html, int at) {
        return at >= 0 && at < html.length() && (Character.isLetterOrDigit(html.charAt(at)) || html.charAt(at) == '_'
                || html.charAt(at) == '-');
    }
}
