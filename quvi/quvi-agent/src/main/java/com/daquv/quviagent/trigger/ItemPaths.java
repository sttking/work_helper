package com.daquv.quviagent.trigger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.daquv.quviagent.store.SessionTitles;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/** item 에서 트리거의 설정이 가리키는 값을 읽는다 — 사건의 출처가 무엇이든 같은 길이다. */
final class ItemPaths {

    static final int MAX_KEY = 200;

    private ItemPaths() {
    }

    static boolean valid(String path) {
        try {
            JsonPointer.compile(path);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** @return 그 자리의 값. 자리가 없거나 null·빈 글이면 null */
    static JsonNode at(JsonNode item, String path) {
        if (item == null || path == null) {
            return null;
        }
        JsonNode value = item.at(path);
        return value.isMissingNode() || value.isNull() || value.isTextual() && value.asText().isBlank() ? null : value;
    }

    /** 열쇠로 쓸 글 — {@value #MAX_KEY}자를 넘으면 그 SHA-256 이다. 값이 없으면 null. */
    static String key(JsonNode item, String path) {
        JsonNode value = at(item, path);
        return value == null ? null : key(value.isValueNode() ? value.asText() : canonical(value));
    }

    /** 대화의 제목으로 쓸 한 줄 — 자리에 글·수가 없으면 null. */
    static String title(JsonNode item, String path) {
        JsonNode value = at(item, path);
        if (value == null || !value.isTextual() && !value.isNumber()) {
            return null;
        }
        String title = SessionTitles.chosen(value.asText());
        return title.isEmpty() ? null : title;
    }

    /** 그 자리에 JSON 의 {@code true} 가 있는가 — 글 {@code "true"} 는 아니다. */
    static boolean isTrue(JsonNode item, String path) {
        JsonNode value = at(item, path);
        return value != null && value.isBoolean() && value.booleanValue();
    }

    static String key(String text) {
        return text.length() <= MAX_KEY ? text : sha256(text);
    }

    /** 칸의 차례가 달라도 같은 값이면 같은 글. */
    static String canonical(JsonNode value) {
        try {
            Object plain = JsonMappers.DEFAULT.treeToValue(value, Object.class);
            return JsonMappers.SORTED.writeValueAsString(plain);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
