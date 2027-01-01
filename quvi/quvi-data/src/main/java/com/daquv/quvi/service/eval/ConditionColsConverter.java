package com.daquv.quvi.service.eval;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

public final class ConditionColsConverter {

    private static final ObjectMapper objectMapper = JsonMappers.DEFAULT;

    private ConditionColsConverter() {
    }

    public static List<Integer> parse(String conditionCols) {
        if (conditionCols == null || conditionCols.isBlank()) return null;
        try {
            return objectMapper.readValue(conditionCols, new TypeReference<List<Integer>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("conditionCols 파싱 실패: value=" + conditionCols, e);
        }
    }

    static String serialize(List<Integer> conditionCols) {
        if (conditionCols == null || conditionCols.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(conditionCols);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("conditionCols 직렬화 실패: value=" + conditionCols, e);
        }
    }
}
