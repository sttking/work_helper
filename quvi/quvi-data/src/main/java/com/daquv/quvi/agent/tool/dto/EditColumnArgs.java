package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * @param maskSamples Masking Format 편집 화면의 예시 행 {@code {note, value, expected}}. 빈 목록은 지운다
 * @param columns 컬럼 여럿의 설명·additivity·Notation·Display Type 을 한 번에 쓴다. 다른 칸과 함께 받지 않는다 — 이름 바꾸기와
 *                Masking·키 이름은 카드로 가는 단건의 길이다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditColumnArgs(
        String columnName,
        String description,
        String additivity,
        String notation,
        String displayType,
        String newName,
        String maskLevel,
        String maskFormat,
        List<Map<String, String>> maskSamples,
        String maskPolicy,
        String encryptionKeyName,
        String decryptionKeyName,
        Boolean confirm,
        List<ColumnEntry> columns) {

    public EditColumnArgs(String columnName, String description, String additivity, String notation,
                          String displayType, String newName, Boolean confirm) {
        this(columnName, description, additivity, notation, displayType, newName, null, null, null, null, null, null,
                confirm, null);
    }

    /** {@code columns} 와 함께 올 수 없는 단건의 칸이 하나라도 있는가. */
    public boolean givesSingleForm() {
        return (columnName != null && !columnName.isBlank()) || description != null || additivity != null
                || notation != null || displayType != null || (newName != null && !newName.isBlank())
                || touchesMasking() || Boolean.TRUE.equals(confirm);
    }

    /** 카드로만 바뀌는 칸 — 하나라도 오면 이 호출은 아무것도 쓰지 않고 카드를 세운다. */
    public boolean touchesMasking() {
        return maskLevel != null || maskFormat != null || maskSamples != null || maskPolicy != null
                || encryptionKeyName != null || decryptionKeyName != null;
    }

    /** 항목은 단건과 같은 뜻의 칸만 받는다 — 모르는 칸은 읽기 실패로 돌아와, 이름 바꾸기가 조용히 빠지는 일이 없다. */
    public record ColumnEntry(String column, String description, String additivity, String notation,
                              String displayType) {}
}
