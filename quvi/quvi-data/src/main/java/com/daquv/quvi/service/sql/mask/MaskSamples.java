package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Masking Format 편집 화면의 미리보기 예시 — {@code [{"note","value","expected"}]}. 가리는 판정과 무관한
 * 저작 보조물이라 받을 때 모양과 크기만 맞춘다.
 */
public final class MaskSamples {

    // 저장 칸이 VARCHAR(4000) 이고 DBMS 에 따라 byte 로 센다.
    private static final int MAX_BYTES = 4000;
    private static final int MAX_ROWS = 20;
    private static final int MAX_FIELD_LENGTH = 200;
    private static final List<String> FIELDS = List.of("note", "value", "expected");

    private MaskSamples() {
    }

    /**
     * 저장할 형태로 맞춘다. 빈 행(세 칸이 다 빈)은 버리고, 남는 행이 없으면 빈 문자열(지움)이다.
     * 모양이 틀리거나 너무 크면 이유를 담아 던진다.
     */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Object parsed;
        try {
            parsed = JsonMappers.DEFAULT.readValue(raw, Object.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Masking preview samples are not valid JSON.");
        }
        if (!(parsed instanceof List<?> rows)) {
            throw new IllegalArgumentException("Masking preview samples must be a list.");
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Each masking preview sample must be an object.");
            }
            Map<String, String> clean = new LinkedHashMap<>();
            boolean empty = true;
            for (String field : FIELDS) {
                Object v = map.get(field);
                String text = v == null ? "" : String.valueOf(v);
                if (text.length() > MAX_FIELD_LENGTH) {
                    throw new IllegalArgumentException("A masking preview sample is longer than "
                            + MAX_FIELD_LENGTH + " characters.");
                }
                empty &= text.isEmpty();
                clean.put(field, text);
            }
            if (!empty) {
                out.add(clean);
            }
        }
        if (out.size() > MAX_ROWS) {
            throw new IllegalArgumentException("Up to " + MAX_ROWS + " masking preview samples can be saved.");
        }
        if (out.isEmpty()) {
            return "";
        }
        String json;
        try {
            json = JsonMappers.DEFAULT.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IllegalArgumentException("Masking preview samples are too long to save. Remove some rows.");
        }
        return json;
    }
}
